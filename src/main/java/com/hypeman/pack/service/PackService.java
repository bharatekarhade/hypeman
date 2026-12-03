package com.hypeman.pack.service;

import com.hypeman.common.ApplicationException;
import com.hypeman.common.Ids;
import com.hypeman.media.model.VideoEdits;
import com.hypeman.media.service.MediaStorage;
import com.hypeman.media.service.MediaStorage.PresignedUpload;
import com.hypeman.pack.model.CatalogPack;
import com.hypeman.pack.model.Clip;
import com.hypeman.pack.model.ClipMedia;
import com.hypeman.pack.model.ClipPreview;
import com.hypeman.pack.model.ClipRole;
import com.hypeman.pack.model.ClipStatus;
import com.hypeman.pack.model.ClipTrim;
import com.hypeman.pack.model.ClipUpload;
import com.hypeman.pack.model.ClipUploadLog;
import com.hypeman.pack.model.ClipUploadedEvent;
import com.hypeman.pack.model.Pack;
import com.hypeman.pack.model.PackReport;
import com.hypeman.pack.model.PackDownload;
import com.hypeman.pack.model.PackDownloadStats;
import com.hypeman.pack.model.PackStatus;
import com.hypeman.pack.repository.ClipRepository;
import com.hypeman.pack.repository.ClipUploadLogRepository;
import com.hypeman.pack.repository.PackDownloadRepository;
import com.hypeman.pack.repository.PackReportRepository;
import com.hypeman.pack.repository.PackRepository;
import com.hypeman.purchase.service.PurchaseService;
import com.hypeman.user.model.UserDeletingEvent;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PackService {

    /** What a clip can be uploaded as, and the file extension its original gets: a video, or sound alone. */
    private static final Map<String, String> UPLOAD_TYPES = Map.of(
            "video/mp4", "mp4", "video/quicktime", "mov",
            "audio/mp4", "m4a", "audio/x-m4a", "m4a", "audio/aac", "aac", "audio/mpeg", "mp3",
            "audio/wav", "wav", "audio/x-wav", "wav", "audio/x-caf", "caf");
    private static final int MAX_TITLE_LENGTH = 60;
    private static final int MAX_CAPTION_LENGTH = 120;
    /** Limits on one person's community packs: unfinished (draft or rejected), waiting for review, and live. */
    static final int MAX_UNFINISHED = 10;
    static final int MAX_IN_REVIEW = 3;
    static final int MAX_LIVE = 10;
    /** Someone's uploads: at most this many in any 24 hours, and this many bytes in any 30 days. */
    static final int MAX_UPLOADS_A_DAY = 20;
    static final long MAX_BYTES_A_MONTH = 2L * 1024 * 1024 * 1024;
    /** The community terms a user accepts when submitting a pack. */
    static final String COMMUNITY_TERMS_VERSION = "2026-12";
    /** Names that would pose as Hypeman or its staff, checked with spaces and punctuation taken out. */
    private static final Pattern RESERVED_NAME = Pattern.compile("hypeman|official|admin|support|moderator|staff",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PRODUCT_ID = Pattern.compile("[A-Za-z0-9-]+(\\.[A-Za-z0-9_-]+)+");
    /** Processing a 10-second clip takes seconds; one PROCESSING this long was lost, e.g. to a restart. */
    private static final Duration STUCK_PROCESSING = Duration.ofMinutes(10);

    private final PackRepository packRepository;
    private final ClipRepository clipRepository;
    private final PackDownloadRepository downloadRepository;
    private final ClipUploadLogRepository uploadLog;
    private final PackReportRepository reportRepository;
    private final MediaStorage mediaStorage;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final PurchaseService purchases;

    public PackService(PackRepository packRepository, ClipRepository clipRepository, PackDownloadRepository downloadRepository,
                       ClipUploadLogRepository uploadLog, PackReportRepository reportRepository, MediaStorage mediaStorage, Clock clock,
                       ApplicationEventPublisher events, PurchaseService purchases) {
        this.reportRepository = reportRepository;
        this.packRepository = packRepository;
        this.clipRepository = clipRepository;
        this.downloadRepository = downloadRepository;
        this.uploadLog = uploadLog;
        this.mediaStorage = mediaStorage;
        this.clock = clock;
        this.events = events;
        this.purchases = purchases;
    }

    @Transactional
    public Pack createDefaultPack(String title, String description, boolean isExplicit) {
        return createDefaultPack(title, description, isExplicit, null);
    }

    /** @param productId the App Store product that sells it; null for a free pack */
    @Transactional
    public Pack createDefaultPack(String title, String description, boolean isExplicit, String productId) {
        if (title == null || title.isBlank() || title.trim().length() > MAX_TITLE_LENGTH) {
            throw new ApplicationException("VALIDATION_FAILED", "The title must not be blank or over 60 characters.");
        }
        if (productId != null && !PRODUCT_ID.matcher(productId).matches()) {
            throw new ApplicationException("VALIDATION_FAILED", "The product id must be a reverse-DNS id like com.hypeman.pack.coach.");
        }
        if (productId != null && packRepository.findByProductId(productId).isPresent()) {
            throw new ApplicationException("VALIDATION_FAILED", "Another pack is already sold as " + productId + ".");
        }
        String trimmed = title.trim();
        Pack pack = Pack.defaultPack(uniqueSlug(trimmed), trimmed, description, isExplicit);
        return packRepository.save(productId == null ? pack : pack.sellAs(productId));
    }

    /** A free draft for a signed-in user, who owns it from now on. Packs anyone makes are free (community packs). */
    @Transactional
    public Pack createPack(UUID owner, String title, String description, boolean isExplicit) {
        Objects.requireNonNull(owner, "owner");
        if (title == null || title.isBlank() || title.trim().length() > MAX_TITLE_LENGTH) {
            throw new ApplicationException("VALIDATION_FAILED", "The title must not be blank or over 60 characters.");
        }
        if (description == null || description.trim().length() > 500) {
            throw new ApplicationException("VALIDATION_FAILED", "The description must not be missing or over 500 characters.");
        }
        if (count(owner, PackStatus.DRAFT, PackStatus.REJECTED) >= MAX_UNFINISHED) {
            throw new ApplicationException("LIMIT_REACHED",
                    "You have " + MAX_UNFINISHED + " packs on the go. Finish or delete one to start another.");
        }
        String trimmed = title.trim();
        return packRepository.save(Pack.ownedBy(owner, uniqueSlug(trimmed), trimmed, description.trim(), isExplicit));
    }

    /** @param actingAs the pack's owner: Pack.HYPEMAN for the admin page, else the signed-in user */
    @Transactional
    public ClipUpload requestClipUpload(UUID packId, UUID actingAs, ClipRole role, String caption, String contentType, long sizeBytes) {
        return requestClipUpload(packId, actingAs, role, caption, contentType, sizeBytes, null);
    }

    /** @param trim the part of the video to keep, or null for all of it */
    @Transactional
    public ClipUpload requestClipUpload(UUID packId, UUID actingAs, ClipRole role, String caption, String contentType, long sizeBytes,
                                        ClipTrim trim) {
        return requestClipUpload(packId, actingAs, role, caption, contentType, sizeBytes, trim, null);
    }

    /** @param edits crop, rotation, mirroring, the still and a volume boost for processing to apply; null for none */
    @Transactional
    public ClipUpload requestClipUpload(UUID packId, UUID actingAs, ClipRole role, String caption, String contentType, long sizeBytes,
                                        ClipTrim trim, VideoEdits edits) {
        Pack pack = changeablePack(packId, actingAs);
        // Only Hypeman's packs change while live (decision 12); anyone else's never gets this far once it's live.
        boolean live = pack.getStatus() == PackStatus.PUBLISHED;
        if (caption == null || caption.isBlank() || caption.trim().length() > MAX_CAPTION_LENGTH) {
            throw new ApplicationException("VALIDATION_FAILED", "The caption must not be blank or over 120 characters.");
        }
        String extension = contentType == null ? null : UPLOAD_TYPES.get(contentType.toLowerCase(Locale.ROOT));
        if (extension == null) {
            throw new ApplicationException("UNSUPPORTED_FILE_TYPE", "Upload a video (MP4 or MOV) or an audio file (M4A, MP3, WAV, CAF or AAC).");
        }
        if (trim != null && (trim.startMs() < 0 || trim.endMs() <= trim.startMs())) {
            throw new ApplicationException("VALIDATION_FAILED", "The part to keep must start at 0 or later and end after it starts.");
        }
        if (trim != null && trim.lengthMs() > ClipTrim.MAX_LENGTH_MS) {
            throw new ApplicationException("VALIDATION_FAILED", "The part to keep can be up to 15 seconds.");
        }
        if (edits != null && edits.problem() != null) {
            throw new ApplicationException("VALIDATION_FAILED", edits.problem());
        }
        countUpload(actingAs, packId, sizeBytes);
        if (live) {
            // A live pack has all four clips; the new video waits beside the current one, which stays live until it's
            // processed. Its line is changed on its own (editCaption), so a failed upload can't leave a mismatched line.
            Clip clip = clipRepository.findByPackIdAndRole(packId, role)
                    .orElseThrow(() -> new ApplicationException("CLIP_NOT_FOUND", "That clip doesn't exist."));
            clip.replacementStarted(sourceKey(packId, role, Ids.uuidV7(clock), extension), trim, edits);
            PresignedUpload upload = mediaStorage.presignUpload(clip.getPendingSourceKey(), contentType, sizeBytes);
            return new ClipUpload(clip.getId(), upload.url(), upload.headers(), upload.expiresAt());
        }
        String trimmedCaption = caption.trim();
        Clip clip = clipRepository.findByPackIdAndRole(packId, role)
                .orElseGet(() -> clipRepository.save(new Clip(packId, role, trimmedCaption)));
        clip.updateCaption(trimmedCaption);
        clip.uploadStarted(sourceKey(packId, role, Ids.uuidV7(clock), extension), trim, edits);
        PresignedUpload upload = mediaStorage.presignUpload(clip.getSourceKey(), contentType, sizeBytes);
        return new ClipUpload(clip.getId(), upload.url(), upload.headers(), upload.expiresAt());
    }

    /**
     * Confirms the upload reached S3 and queues it for ClipProcessor; the clip turns READY or FAILED when that's done.
     * Each attempt has its own key, so a file at it can only be this attempt's upload, never an earlier one's. Calling
     * again changes nothing while processing runs or once it's READY, and retries a FAILED clip or a stuck one.
     */
    @Transactional
    public Clip completeClipUpload(UUID clipId, UUID actingAs) {
        Clip clip = clipRepository.findById(clipId)
                .orElseThrow(() -> new ApplicationException("CLIP_NOT_FOUND", "That clip doesn't exist."));
        changeablePack(clip.getPackId(), actingAs);
        if (clip.getPendingSourceKey() != null) {
            return completeReplacement(clip);
        }
        boolean processing = clip.getStatus() == ClipStatus.PROCESSING
                && (clip.getUpdatedAt() == null || clip.getUpdatedAt().isAfter(clock.instant().minus(STUCK_PROCESSING)));
        if (processing || clip.getStatus() == ClipStatus.READY) {
            return clip;
        }
        if (clip.getSourceKey() == null || mediaStorage.sizeOf(clip.getSourceKey()) < 0) {
            throw new ApplicationException("UPLOAD_NOT_FOUND", "The clip's video hasn't been uploaded yet.");
        }
        clip.markProcessing();
        events.publishEvent(new ClipUploadedEvent(clip.getId(), clip.getSourceKey(), clip.getTrim(), clip.getEdits()));
        return clip;
    }

    /** The same for a live pack's replacement video: the live clip stays as it is while this one is processed. */
    private Clip completeReplacement(Clip clip) {
        boolean processing = clip.getPendingStatus() == ClipStatus.PROCESSING
                && (clip.getUpdatedAt() == null || clip.getUpdatedAt().isAfter(clock.instant().minus(STUCK_PROCESSING)));
        if (processing) {
            return clip;
        }
        if (mediaStorage.sizeOf(clip.getPendingSourceKey()) < 0) {
            throw new ApplicationException("UPLOAD_NOT_FOUND", "The clip's video hasn't been uploaded yet.");
        }
        clip.replacementProcessing();
        events.publishEvent(new ClipUploadedEvent(clip.getId(), clip.getPendingSourceKey(), clip.getPendingTrim(), clip.getPendingEdits()));
        return clip;
    }

    /**
     * New details for a draft or live pack. A live one's phones pick them up with the next version. The free/paid choice,
     * App Store product and slug can't change.
     */
    @Transactional
    public Pack editPack(UUID packId, UUID actingAs, String title, String description, boolean isExplicit) {
        Pack pack = changeablePack(packId, actingAs);
        if (title == null || title.isBlank() || title.trim().length() > MAX_TITLE_LENGTH) {
            throw new ApplicationException("VALIDATION_FAILED", "The title must not be blank or over 60 characters.");
        }
        if (description == null) {
            throw new ApplicationException("VALIDATION_FAILED", "The description must not be missing.");
        }
        return pack.edit(title.trim(), description.trim(), isExplicit);
    }

    /** A clip's spoken line, changed on its own: on a live pack, phones pick it up with the next version. */
    @Transactional
    public Clip editCaption(UUID clipId, UUID actingAs, String caption) {
        Clip clip = clipRepository.findById(clipId)
                .orElseThrow(() -> new ApplicationException("CLIP_NOT_FOUND", "That clip doesn't exist."));
        Pack pack = changeablePack(clip.getPackId(), actingAs);
        if (caption == null || caption.isBlank() || caption.trim().length() > MAX_CAPTION_LENGTH) {
            throw new ApplicationException("VALIDATION_FAILED", "The caption must not be blank or over 120 characters.");
        }
        clip.updateCaption(caption.trim());
        pack.contentChanged();
        return clip;
    }

    /**
     * The pack, if it's {@code actingAs}'s own. Anyone else's looks like a pack that doesn't exist, so ids don't leak.
     *
     * @param actingAs Pack.HYPEMAN for the admin page, else the signed-in user; never null
     */
    private Pack ownPack(UUID packId, UUID actingAs) {
        Objects.requireNonNull(actingAs, "actingAs");
        Pack pack = findPack(packId);
        if (!actingAs.equals(pack.getOwnerUserId())) {
            throw new ApplicationException("PACK_NOT_FOUND", "That pack doesn't exist.");
        }
        return pack;
    }

    /**
     * The owner's pack, if it may change now. Hypeman's: while a draft, in review or live (decision 12). Anyone
     * else's: only while a draft or rejected, so what was reviewed is what stays in review and goes live.
     */
    private Pack changeablePack(UUID packId, UUID actingAs) {
        Pack pack = ownPack(packId, actingAs);
        PackStatus status = pack.getStatus();
        if (Pack.HYPEMAN.equals(actingAs)) {
            if (status != PackStatus.DRAFT && status != PackStatus.IN_REVIEW && status != PackStatus.PUBLISHED) {
                throw new ApplicationException("PACK_NOT_EDITABLE", "A pulled pack can't be changed.");
            }
        } else if (status != PackStatus.DRAFT && status != PackStatus.REJECTED) {
            throw new ApplicationException("PACK_NOT_EDITABLE",
                    "A pack in review or in the store can't change. Remove it and submit a new one.");
        }
        return pack;
    }

    /**
     * Short-lived links to watch a processed clip, for whoever made the pack: its still and its video as people get
     * them. Null while it has none yet.
     */
    public ClipLinks links(Clip clip) {
        if (clip.getStatus() != ClipStatus.READY || clip.getVideoKey() == null) {
            return new ClipLinks(null, null);
        }
        return new ClipLinks(clip.getThumbKey() != null ? mediaStorage.presignDownload(clip.getThumbKey()) : null,
                mediaStorage.presignDownload(clip.getVideoKey()));
    }

    public record ClipLinks(URI thumbUrl, URI videoUrl) {
    }

    /**
     * Logs a user's upload against their limits, or refuses it when they're over: 20 in any 24 hours, 2 GB in any 30
     * days. The size is the one the presigned link is signed for, so S3 refuses any other. Hypeman's aren't limited.
     */
    private void countUpload(UUID user, UUID packId, long sizeBytes) {
        if (Pack.HYPEMAN.equals(user)) {
            return;
        }
        Instant now = clock.instant();
        if (uploadLog.countByUserIdAndCreatedAtAfter(user, now.minus(Duration.ofDays(1))) >= MAX_UPLOADS_A_DAY) {
            throw new ApplicationException("LIMIT_REACHED",
                    "That's " + MAX_UPLOADS_A_DAY + " uploads in a day. Try again tomorrow.");
        }
        if (uploadLog.bytesSince(user, now.minus(Duration.ofDays(30))) + sizeBytes > MAX_BYTES_A_MONTH) {
            throw new ApplicationException("LIMIT_REACHED",
                    "You've uploaded 2 GB this month. Shorter or smaller videos will fit, or try again later.");
        }
        uploadLog.save(new ClipUploadLog(Ids.uuidV7(clock), user, packId, sizeBytes, now));
    }

    private long count(UUID owner, PackStatus... statuses) {
        return packRepository.countByOwnerUserIdAndStatusIn(owner, List.of(statuses));
    }

    private boolean everyRoleReady(UUID packId) {
        List<Clip> clips = clipRepository.findByPackIdOrderByRole(packId);
        return Arrays.stream(ClipRole.values())
                .allMatch(role -> clips.stream().anyMatch(clip -> clip.getRole() == role && clip.getStatus() == ClipStatus.READY));
    }

    /** Someone's own packs with their clips, newest first, whatever their status. */
    @Transactional(readOnly = true)
    public List<CatalogPack> ownedBy(UUID owner) {
        return withClips(packRepository.findByOwnerUserIdOrderByCreatedAtDesc(Objects.requireNonNull(owner, "owner")));
    }

    /** One of someone's own packs with its clips; anyone else's doesn't exist for them. */
    @Transactional(readOnly = true)
    public CatalogPack ownPackWithClips(UUID packId, UUID owner) {
        return withClips(List.of(ownPack(packId, owner))).getFirst();
    }

    /**
     * Sends a user's draft (or a rejected pack, fixed) for review. It needs all four clips ready, a name to show as
     * "by …" that doesn't pose as Hypeman, and the community terms accepted. The name is saved onto the pack now.
     *
     * @param ownerName the owner's display name as it is now
     */
    @Transactional
    public Pack submit(UUID packId, UUID owner, String ownerName, boolean termsAccepted) {
        Pack pack = ownPack(packId, owner);
        if (Pack.HYPEMAN.equals(owner) || (pack.getStatus() != PackStatus.DRAFT && pack.getStatus() != PackStatus.REJECTED)) {
            throw new ApplicationException("PACK_NOT_EDITABLE", "This pack is already in review or in the store.");
        }
        if (!everyRoleReady(packId)) {
            throw new ApplicationException("PACK_CLIPS_NOT_READY", "All four clips must be ready before submitting the pack.");
        }
        String name = ownerName == null ? "" : ownerName.trim();
        if (name.isEmpty()) {
            throw new ApplicationException("NAME_REQUIRED", "Set the name shown on your packs first.");
        }
        if (RESERVED_NAME.matcher(name.replaceAll("[^\\p{L}\\p{N}]", "")).find()) {
            throw new ApplicationException("VALIDATION_FAILED", "That name is kept for Hypeman. Pick another one for your packs.");
        }
        if (!termsAccepted) {
            throw new ApplicationException("VALIDATION_FAILED", "Accept the community terms to submit.");
        }
        if (count(owner, PackStatus.IN_REVIEW) >= MAX_IN_REVIEW) {
            throw new ApplicationException("LIMIT_REACHED",
                    "You have " + MAX_IN_REVIEW + " packs waiting for review. Submit this one once one of them is through.");
        }
        if (count(owner, PackStatus.PUBLISHED) >= MAX_LIVE) {
            throw new ApplicationException("LIMIT_REACHED",
                    "You have " + MAX_LIVE + " packs in the store. Remove one to submit another.");
        }
        return pack.submit(name, COMMUNITY_TERMS_VERSION, clock.instant());
    }

    /**
     * A user removing their own pack. One nobody can see yet (a draft, in review, or rejected) is deleted; a live one
     * leaves the store, and people who downloaded it keep it. Removing a pack that's already gone changes nothing.
     */
    @Transactional
    public void removeOwnPack(UUID packId, UUID owner) {
        Pack pack = ownPack(packId, owner);
        switch (pack.getStatus()) {
            case PUBLISHED -> pack.remove();
            case REMOVED -> { }
            default -> packRepository.delete(pack);
        }
    }

    /** Submitted packs waiting for review, oldest first, with their clips. */
    @Transactional(readOnly = true)
    public List<CatalogPack> reviewQueue() {
        return withClips(packRepository.findByStatusOrderBySubmittedAtAsc(PackStatus.IN_REVIEW));
    }

    /**
     * Approves a submitted pack into the store, as it was when reviewed: {@code reviewedVersion} is the content version
     * the reviewer watched, and a pack that changed since is refused, to be looked at again.
     */
    @Transactional
    public Pack approve(UUID packId, int reviewedVersion) {
        Pack pack = inReview(packId);
        if (pack.getContentVersion() != reviewedVersion) {
            throw new ApplicationException("PACK_CHANGED", "This pack changed since you watched it. Look at it again.");
        }
        if (!everyRoleReady(packId)) {
            throw new ApplicationException("PACK_CLIPS_NOT_READY", "All four clips must be ready before approving the pack.");
        }
        return pack.approve(reviewedVersion);
    }

    /** Sends a submitted pack back to its owner with the reason, to fix and resubmit. */
    @Transactional
    public Pack reject(UUID packId, String reason) {
        Pack pack = inReview(packId);
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new ApplicationException("VALIDATION_FAILED", "Give a reason, up to 500 characters: the owner sees it.");
        }
        return pack.reject(reason.trim());
    }

    /**
     * Takes a pack out of the store for breaking the rules, whatever its state, and closes its open reports as acted on.
     * Phones that have it delete it too (unlike an owner's own removal).
     */
    @Transactional
    public Pack takeDown(UUID packId, String reason) {
        Pack pack = findPack(packId);
        if (pack.getTakenDownAt() != null) {
            throw new ApplicationException("ALREADY_TAKEN_DOWN", "This pack is already taken down.");
        }
        if (reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new ApplicationException("VALIDATION_FAILED", "Give a reason, up to 500 characters: the owner sees it.");
        }
        reportRepository.closeOpen(packId, PackReport.Status.ACTIONED);
        return pack.takeDown(reason.trim(), clock.instant());
    }

    /**
     * Someone is deleting their account: packs nobody has seen (a draft, rejected or in review) are deleted, and public
     * ones (live or removed by them) are taken down, so phones that have them delete them too: they carry the person's
     * voice. Runs in the deleting transaction, before the user row goes and the packs' owner link is cleared.
     */
    @EventListener
    void onUserDeleting(UserDeletingEvent event) {
        for (Pack pack : packRepository.findByOwnerUserIdOrderByCreatedAtDesc(event.userId())) {
            switch (pack.getStatus()) {
                case PUBLISHED, REMOVED -> {
                    if (pack.getTakenDownAt() == null) {
                        reportRepository.closeOpen(pack.getId(), PackReport.Status.ACTIONED);
                        pack.takeDown("Its maker deleted their account.", clock.instant());
                    }
                }
                default -> packRepository.delete(pack);
            }
        }
        packRepository.flush();
    }

    /** Of these packs, the ones taken down: a phone that has them deletes them. Unknown ids are left out. */
    @Transactional(readOnly = true)
    public List<UUID> takenDown(Collection<UUID> packIds) {
        return packRepository.findAllById(packIds).stream()
                .filter(pack -> pack.getTakenDownAt() != null)
                .map(Pack::getId)
                .toList();
    }

    /** Closes a pack's open reports as dismissed: a pack they hid comes back to the store. Returns how many. */
    @Transactional
    public int dismissReports(UUID packId) {
        findPack(packId);
        return reportRepository.closeOpen(packId, PackReport.Status.DISMISSED);
    }

    /** Open reports, grouped by pack, the pack with the oldest report first. */
    @Transactional(readOnly = true)
    public List<ReportedPack> openReports() {
        Map<UUID, List<PackReport>> byPack = new LinkedHashMap<>();
        for (PackReport report : reportRepository.findByStatusOrderByCreatedAtAsc(PackReport.Status.OPEN)) {
            byPack.computeIfAbsent(report.getPackId(), id -> new ArrayList<>()).add(report);
        }
        Set<UUID> hidden = reportRepository.reportedByAtLeast(ReportService.HIDE_AFTER);
        return packRepository.findAllById(byPack.keySet()).stream()
                .sorted(Comparator.comparing(pack -> byPack.get(pack.getId()).getFirst().getCreatedAt()))
                .map(pack -> new ReportedPack(pack, !Pack.HYPEMAN.equals(pack.getOwnerUserId()) && hidden.contains(pack.getId()),
                        byPack.get(pack.getId())))
                .toList();
    }

    /** @param hidden left out of the store until the reports are handled */
    public record ReportedPack(Pack pack, boolean hidden, List<PackReport> reports) {
    }

    private Pack inReview(UUID packId) {
        Pack pack = findPack(packId);
        if (pack.getStatus() != PackStatus.IN_REVIEW) {
            throw new ApplicationException("PACK_NOT_IN_REVIEW", "This pack isn't waiting for review.");
        }
        return pack;
    }

    /**
     * Hypeman's own draft goes live once all four clips are ready. Anyone else's pack goes live only through review
     * (approve), which checks it's the version that was watched.
     */
    @Transactional
    public Pack publish(UUID packId) {
        Pack pack = findPack(packId);
        if (!Pack.HYPEMAN.equals(pack.getOwnerUserId())) {
            throw new ApplicationException("PACK_NOT_EDITABLE", "Someone else's pack goes live through review: approve it.");
        }
        if (pack.getStatus() != PackStatus.DRAFT && pack.getStatus() != PackStatus.IN_REVIEW) {
            throw new ApplicationException("PACK_NOT_EDITABLE", "Only a draft pack can be published.");
        }
        if (!everyRoleReady(packId)) {
            throw new ApplicationException("PACK_CLIPS_NOT_READY", "All four clips must be ready before publishing the pack.");
        }
        return pack.publish();
    }

    /** Takes a live pack out of the store. People who bought it can still download it (see media). */
    @Transactional
    public Pack remove(UUID packId) {
        Pack pack = findPack(packId);
        if (pack.getStatus() != PackStatus.PUBLISHED) {
            throw new ApplicationException("PACK_NOT_LIVE", "Only a live pack can be pulled.");
        }
        return pack.remove();
    }

    @Transactional(readOnly = true)
    public List<Pack> published() {
        return packRepository.findByStatusOrderByFeaturedRankAsc(PackStatus.PUBLISHED);
    }

    /** Every published pack with its clips. */
    @Transactional(readOnly = true)
    public List<CatalogPack> catalog() {
        return catalog(null, null);
    }

    /** The store's two shelves: Hypeman's own packs, and everyone else's (community packs). */
    public enum Section {
        FEATURED, COMMUNITY
    }

    /**
     * The store as someone sees it: one section or both, without the packs of people they blocked. Featured packs keep
     * their featured order; community packs are newest first.
     *
     * @param section null for both
     * @param viewer  the signed-in user, or null
     */
    @Transactional(readOnly = true)
    public List<CatalogPack> catalog(Section section, UUID viewer) {
        Set<UUID> blocked = viewer == null ? Set.of() : packRepository.blockedBy(viewer);
        // Three open reports from different signed-in people hide a community pack until they're handled.
        Set<UUID> reported = reportRepository.reportedByAtLeast(ReportService.HIDE_AFTER);
        List<Pack> live = published().stream()
                .filter(pack -> Pack.HYPEMAN.equals(pack.getOwnerUserId()) || !reported.contains(pack.getId()))
                .filter(pack -> section == null || (section == Section.FEATURED) == Pack.HYPEMAN.equals(pack.getOwnerUserId()))
                .filter(pack -> !blocked.contains(pack.getOwnerUserId()))
                .sorted(Comparator.comparing((Pack pack) -> !Pack.HYPEMAN.equals(pack.getOwnerUserId()))
                        .thenComparing(Pack::getSubmittedAt, Comparator.nullsFirst(Comparator.reverseOrder())))
                .toList();
        return withClips(live);
    }

    /** The pulled ones among these packs, with their clips: the ones a buyer can no longer find in the store. */
    @Transactional(readOnly = true)
    public List<CatalogPack> pulled(Collection<UUID> packIds) {
        if (packIds.isEmpty()) {
            return List.of();
        }
        return withClips(packRepository.findAllById(packIds).stream()
                .filter(pack -> pack.getStatus() == PackStatus.REMOVED)
                .toList());
    }

    /** Every pack whatever its status, newest first, for the admin. */
    @Transactional(readOnly = true)
    public List<CatalogPack> allPacks() {
        return withClips(packRepository.findAllByOrderByCreatedAtDesc());
    }

    /** One pack whatever its status, for the admin. */
    @Transactional(readOnly = true)
    public CatalogPack pack(UUID packId) {
        return withClips(List.of(findPack(packId))).getFirst();
    }

    /**
     * Signed links to a published pack's videos: anyone's for a free pack, signed in or not; for a paid one, only for its
     * buyer, who must be signed in. A pulled paid pack still downloads for its buyers; to anyone else, and for a pulled
     * free pack, it looks like one that doesn't exist, as does any other pack that isn't published. Each download is
     * counted for the pack's numbers; a signed-out one counts as a download but not as a person.
     *
     * @param userId            the signed-in user; null when signed out
     * @param signedTransaction the pack's StoreKit purchase, for one the server hasn't recorded yet; may be null
     */
    @Transactional
    public List<ClipMedia> media(UUID packId, UUID userId, String signedTransaction) {
        return media(packId, userId, signedTransaction, true);
    }

    /** @param countDownload false for a phone refreshing a pack it already has, after the pack was edited */
    @Transactional
    public List<ClipMedia> media(UUID packId, UUID userId, String signedTransaction, boolean countDownload) {
        Pack pack = packRepository.findById(packId)
                .filter(found -> found.getStatus() == PackStatus.PUBLISHED || found.getStatus() == PackStatus.REMOVED)
                .orElseThrow(() -> new ApplicationException("PACK_NOT_FOUND", "That pack doesn't exist."));
        if (!pack.isFree() && userId == null) {
            // A transaction alone isn't enough: every paid download belongs to an account.
            if (pack.getStatus() == PackStatus.REMOVED) {
                throw new ApplicationException("PACK_NOT_FOUND", "That pack doesn't exist.");
            }
            throw new ApplicationException("UNAUTHORIZED", "Sign in to download this pack.");
        }
        boolean bought = !pack.isFree() && purchases.owns(userId, pack, signedTransaction);
        if (pack.getStatus() == PackStatus.REMOVED && !bought) {
            throw new ApplicationException("PACK_NOT_FOUND", "That pack doesn't exist.");
        }
        if (!pack.isFree() && !bought) {
            throw new ApplicationException("PACK_NOT_PURCHASED", "Buy this pack to download it.");
        }
        if (countDownload) {
            downloadRepository.save(new PackDownload(Ids.uuidV7(clock), packId, userId));
        }
        return clipRepository.findByPackIdOrderByRole(packId).stream()
                .sorted(Comparator.comparing(Clip::getRole))
                .map(clip -> new ClipMedia(clip.getRole(), clip.getCaption(), mediaStorage.presignDownload(clip.getVideoKey()),
                        clip.getAlarmKey() != null ? mediaStorage.presignDownload(clip.getAlarmKey()) : null))
                .toList();
    }

    /**
     * A look at a pack in the store before using or buying it: every clip's still and line, and the START clip to watch.
     * A free pack can be watched in full. Only packs in the store have a preview; nothing here counts as a download.
     */
    @Transactional(readOnly = true)
    public List<ClipPreview> preview(UUID packId) {
        Pack pack = packRepository.findById(packId)
                .filter(found -> found.getStatus() == PackStatus.PUBLISHED)
                .orElseThrow(() -> new ApplicationException("PACK_NOT_FOUND", "That pack doesn't exist."));
        return clipRepository.findByPackIdOrderByRole(packId).stream()
                .sorted(Comparator.comparing(Clip::getRole))
                .map(clip -> new ClipPreview(clip.getRole(), clip.getCaption(),
                        clip.getThumbKey() != null ? mediaStorage.presignDownload(clip.getThumbKey()) : null,
                        pack.isFree() || clip.getRole() == ClipRole.START ? mediaStorage.presignDownload(clip.getVideoKey()) : null))
                .toList();
    }

    /**
     * Downloads of every pack, newest pack first, for the admin; a pack nobody downloaded has zeros.
     *
     * @param since only count downloads from then on; null counts them all
     */
    @Transactional(readOnly = true)
    public List<PackDownloads> downloadStats(Instant since) {
        Map<UUID, PackDownloadStats> stats = downloadRepository.statsSince(since != null ? since : Instant.EPOCH).stream()
                .collect(Collectors.toMap(PackDownloadStats::packId, Function.identity()));
        return packRepository.findAllByOrderByCreatedAtDesc().stream()
                .map(pack -> new PackDownloads(pack, stats.getOrDefault(pack.getId(), PackDownloadStats.none(pack.getId()))))
                .toList();
    }

    public record PackDownloads(Pack pack, PackDownloadStats stats) {
    }

    /** The packs with their clips in role order, fetched in two queries however many packs there are. */
    private List<CatalogPack> withClips(List<Pack> packs) {
        Map<UUID, List<Clip>> clipsByPack = clipRepository.findByPackIdIn(packs.stream().map(Pack::getId).toList()).stream()
                .sorted(Comparator.comparing(Clip::getRole))
                .collect(Collectors.groupingBy(Clip::getPackId));
        return packs.stream()
                .map(pack -> new CatalogPack(pack, clipsByPack.getOrDefault(pack.getId(), List.of())))
                .toList();
    }

    private Pack findPack(UUID packId) {
        return packRepository.findById(packId)
                .orElseThrow(() -> new ApplicationException("PACK_NOT_FOUND", "That pack doesn't exist."));
    }

    /** "Leg Day Coach" becomes leg-day-coach, or leg-day-coach-2, -3 and so on if that's taken. */
    private String uniqueSlug(String title) {
        String base = title.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");
        if (base.isEmpty()) {
            base = "pack";
        }
        Set<String> taken = packRepository.findSlugsLike(base);
        if (!taken.contains(base)) {
            return base;
        }
        int n = 2;
        while (taken.contains(base + "-" + n)) {
            n++;
        }
        return base + "-" + n;
    }

    /** A fresh key per upload attempt: reusing one would let a failed replacement complete with the old file. */
    private static String sourceKey(UUID packId, ClipRole role, UUID attemptId, String extension) {
        return "packs/" + packId + "/" + role.name().toLowerCase(Locale.ROOT) + "/source-" + attemptId + "." + extension;
    }
}
