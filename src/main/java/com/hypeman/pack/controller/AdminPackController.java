package com.hypeman.pack.controller;

import com.hypeman.admin.service.AuditLog;
import com.hypeman.media.model.VideoEdits;
import com.hypeman.common.ApplicationException;
import com.hypeman.pack.model.CatalogPack;
import com.hypeman.pack.model.Clip;
import com.hypeman.pack.model.ClipRole;
import com.hypeman.pack.model.ClipStatus;
import com.hypeman.pack.model.ClipTrim;
import com.hypeman.pack.model.ClipUpload;
import com.hypeman.pack.model.Pack;
import com.hypeman.pack.model.PackDownloadStats;
import com.hypeman.pack.model.PackStatus;
import com.hypeman.pack.service.PackService;
import com.hypeman.pack.service.PackService.ClipLinks;
import com.hypeman.pack.service.PackService.PackDownloads;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Making default packs: create a draft, upload a video for each of the four roles straight to S3, confirm each upload,
 * then publish. Behind the admin token (see SecurityConfig), so there's no creator: every pack made here is a default pack.
 * Every change goes in the audit log.
 */
@RestController
@RequestMapping("/v1/admin")
class AdminPackController {

    private final PackService packs;
    private final AuditLog audit;

    AdminPackController(PackService packs, AuditLog audit) {
        this.packs = packs;
        this.audit = audit;
    }

    @GetMapping("/packs")
    List<AdminPackView> list() {
        // The list shows no clips, so it signs no links.
        return packs.allPacks().stream().map(entry -> AdminPackView.of(entry, clip -> new ClipLinks(null, null))).toList();
    }

    /** Downloads of every pack, newest pack first. With {@code since}, only downloads from then on count. */
    @GetMapping("/packs/downloads")
    List<PackDownloadsView> downloads(@RequestParam(required = false) Instant since) {
        return packs.downloadStats(since).stream().map(PackDownloadsView::of).toList();
    }

    @GetMapping("/packs/{packId}")
    AdminPackView get(@PathVariable UUID packId) {
        return AdminPackView.of(packs.pack(packId), packs::links);
    }

    @PostMapping("/packs")
    ResponseEntity<AdminPackView> create(@Valid @RequestBody CreatePackRequest body) {
        Pack pack = packs.createDefaultPack(body.title(), body.description(), body.isExplicit(), body.productId());
        audit.record("pack.create", "pack:" + pack.getId(), body.title());
        return ResponseEntity.created(URI.create("/v1/admin/packs/" + pack.getId())).body(AdminPackView.of(new CatalogPack(pack, List.of()), packs::links));
    }

    /**
     * Step one of a clip: a signed link to PUT the video to. Uploading a role again replaces that role's clip. With a
     * trim, only that part of the video becomes the clip.
     */
    @PostMapping("/packs/{packId}/clips")
    ClipUpload requestUpload(@PathVariable UUID packId, @Valid @RequestBody ClipUploadRequest body) {
        ClipUpload upload = packs.requestClipUpload(packId, Pack.HYPEMAN, body.role(), body.caption(), body.contentType(), body.sizeBytes(),
                body.trim(), body.edits());
        audit.record("clip.upload", "pack:" + packId, body.role().name());
        return upload;
    }

    /** Step two, once the PUT to S3 has finished. */
    @PostMapping("/clips/{clipId}/complete")
    AdminClipView completeUpload(@PathVariable UUID clipId) {
        Clip clip = packs.completeClipUpload(clipId, Pack.HYPEMAN);
        audit.record("clip.complete", "clip:" + clipId, null);
        return AdminClipView.of(clip, packs.links(clip));
    }

    /** New details for a draft or live pack; phones that installed a live one pick them up. */
    @PatchMapping("/packs/{packId}")
    AdminPackView editPack(@PathVariable UUID packId, @Valid @RequestBody EditPackRequest body) {
        packs.editPack(packId, Pack.HYPEMAN, body.title(), body.description(), body.isExplicit());
        audit.record("pack.edit", "pack:" + packId, body.title());
        return AdminPackView.of(packs.pack(packId), packs::links);
    }

    /** A clip's spoken line. A new video goes through the upload steps instead. */
    @PatchMapping("/clips/{clipId}")
    AdminClipView editClip(@PathVariable UUID clipId, @Valid @RequestBody EditClipRequest body) {
        Clip clip = packs.editCaption(clipId, Pack.HYPEMAN, body.caption());
        audit.record("clip.edit", "clip:" + clipId, null);
        return AdminClipView.of(clip, packs.links(clip));
    }

    @PostMapping("/packs/{packId}/publish")
    AdminPackView publish(@PathVariable UUID packId) {
        packs.publish(packId);
        audit.record("pack.publish", "pack:" + packId, null);
        return AdminPackView.of(packs.pack(packId), packs::links);
    }

    /** Takes a live pack out of the store; people who bought it can still download it. */
    @PostMapping("/packs/{packId}/remove")
    AdminPackView remove(@PathVariable UUID packId) {
        packs.remove(packId);
        audit.record("pack.remove", "pack:" + packId, null);
        return AdminPackView.of(packs.pack(packId), packs::links);
    }

    /** @param productId the App Store product that sells it, set up in App Store Connect; leave it out for a free pack */
    record CreatePackRequest(@NotNull String title, @NotNull @Size(max = 500) String description, boolean isExplicit,
                             @Size(max = 100) String productId) {
    }

    record EditPackRequest(@NotNull String title, @NotNull @Size(max = 500) String description, boolean isExplicit) {
    }

    /** The service checks the caption. */
    record EditClipRequest(String caption) {
    }

    /**
     * The service checks the caption, content type and trim, so its error messages match the creator flow's.
     *
     * @param trimStartMs with trimEndMs, the part of the video to keep; leave both out for all of it
     * @param edits       crop, rotation, mirroring, the still and a volume boost; leave out for none
     */
    record ClipUploadRequest(@NotNull ClipRole role, String caption, String contentType, @Positive long sizeBytes,
                             Integer trimStartMs, Integer trimEndMs, VideoEdits edits) {

        ClipTrim trim() {
            if (trimStartMs == null && trimEndMs == null) {
                return null;
            }
            if (trimStartMs == null || trimEndMs == null) {
                throw new ApplicationException("VALIDATION_FAILED", "Give both trimStartMs and trimEndMs, or neither.");
            }
            return new ClipTrim(trimStartMs, trimEndMs);
        }
    }

    record AdminPackView(UUID id, String slug, String title, String description, boolean isExplicit, boolean isFree,
                         String productId, PackStatus status, int contentVersion, List<AdminClipView> clips) {

        static AdminPackView of(CatalogPack entry, Function<Clip, ClipLinks> links) {
            Pack pack = entry.pack();
            return new AdminPackView(pack.getId(), pack.getSlug(), pack.getTitle(), pack.getDescription(), pack.isExplicit(),
                    pack.isFree(), pack.getProductId(), pack.getStatus(), pack.getContentVersion(),
                    entry.clips().stream().map(clip -> AdminClipView.of(clip, links.apply(clip))).toList());
        }
    }

    /** @param people accounts that downloaded it and still exist */
    record PackDownloadsView(UUID packId, String slug, String title, PackStatus status, long downloads, long people,
                             Instant lastDownloadedAt) {

        static PackDownloadsView of(PackDownloads entry) {
            Pack pack = entry.pack();
            PackDownloadStats stats = entry.stats();
            return new PackDownloadsView(pack.getId(), pack.getSlug(), pack.getTitle(), pack.getStatus(), stats.downloads(),
                    stats.people(), stats.lastDownloadedAt());
        }
    }

    /**
     * @param pendingStatus a live clip's replacement video on its way (UPLOADING, PROCESSING or FAILED), or null
     * @param thumbUrl      with videoUrl, short-lived links to watch the processed clip; null until it's READY
     */
    record AdminClipView(UUID id, ClipRole role, String caption, ClipStatus status, String failureReason, ClipStatus pendingStatus,
                         String pendingFailureReason, URI thumbUrl, URI videoUrl, Integer durationMs) {

        static AdminClipView of(Clip clip, ClipLinks links) {
            return new AdminClipView(clip.getId(), clip.getRole(), clip.getCaption(), clip.getStatus(), clip.getFailureReason(),
                    clip.getPendingStatus(), clip.getPendingFailureReason(), links.thumbUrl(), links.videoUrl(), clip.getDurationMs());
        }
    }
}
