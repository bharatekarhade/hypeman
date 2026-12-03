package com.hypeman.pack.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hypeman.TestcontainersConfiguration;
import com.hypeman.common.ApplicationException;
import com.hypeman.media.model.VideoEdits;
import com.hypeman.media.service.ClipTranscoder;
import com.hypeman.media.service.ClipTranscoder.Outputs;
import com.hypeman.media.service.ClipTranscoder.Probe;
import com.hypeman.media.service.ClipTranscoder.TranscodeException;
import com.hypeman.media.service.MediaStorage;
import com.hypeman.media.service.MediaStorage.PresignedUpload;
import com.hypeman.pack.model.Clip;
import com.hypeman.pack.model.ClipRole;
import com.hypeman.pack.model.ClipStatus;
import com.hypeman.pack.model.ClipTrim;
import com.hypeman.pack.model.ClipUpload;
import com.hypeman.pack.model.Pack;
import com.hypeman.pack.model.PackStatus;
import com.hypeman.pack.repository.ClipRepository;
import com.hypeman.pack.repository.PackRepository;
import com.hypeman.user.repository.UserRepository;
import com.hypeman.user.model.User;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Default packs from creation to publishing, on real Postgres. S3 is mocked: an upload "exists" when sizeOf says so. So is
 * ffmpeg (ClipTranscoderTests covers the real thing), but processing still runs on its own thread, so tests wait for it.
 * Every title carries a random word, so tests sharing the database never collide on slugs.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("local")
class PackServiceTests {

    private static final long SIZE = 4_200_000;

    /** The admin acts on default packs, which have no creator. */
    private static final UUID ADMIN = Pack.HYPEMAN;

    @Autowired
    PackService service;

    @Autowired
    PackRepository packs;

    @Autowired
    UserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ClipRepository clips;

    @Autowired
    ClipProcessor processor;

    @MockitoBean
    MediaStorage media;

    @MockitoBean
    ClipTranscoder transcoder;

    @BeforeEach
    void fakeS3AndFfmpeg() {
        when(transcoder.probe(any())).thenReturn(new Probe(4_200, true, true));
        when(transcoder.transcode(any(), any(), anyLong(), anyLong(), any()))
                .thenReturn(new Outputs(Path.of("video.mp4"), Path.of("audio.m4a"), Path.of("alarm.caf"), Path.of("thumb.jpg")));
        when(transcoder.transcodeSoundOnly(any(), any(), anyLong(), anyLong(), any(), any()))
                .thenReturn(new Outputs(Path.of("video.mp4"), Path.of("audio.m4a"), Path.of("alarm.caf"), Path.of("thumb.jpg")));
        when(media.presignUpload(anyString(), anyString(), anyLong())).thenAnswer(call -> new PresignedUpload(
                URI.create("https://hypeman-media-test.s3.ap-northeast-1.amazonaws.com/" + call.getArgument(0)),
                Map.of("Content-Type", call.getArgument(1)),
                Instant.parse("2026-10-21T09:15:00Z")));
        when(media.sizeOf(anyString())).thenReturn(SIZE);
    }

    @Test
    void aNewPackIsAFreeDraftWithASlugFromItsTitle() {
        String word = word();

        Pack pack = service.createDefaultPack("  Leg Day Coach " + word + "!  ", "Yells about squats", false);

        assertThat(pack.getSlug()).isEqualTo("leg-day-coach-" + word);
        assertThat(pack.getTitle()).isEqualTo("Leg Day Coach " + word + "!");
        assertThat(pack.getStatus()).isEqualTo(PackStatus.DRAFT);
        assertThat(pack.isFree()).isTrue();
        assertThat(pack.getCreatorId()).isNull();
    }

    @Test
    void theSameTitleGetsNumberedSlugs() {
        String title = "Coach " + word();
        String base = title.toLowerCase().replace(' ', '-');

        assertThat(service.createDefaultPack(title, "One", false).getSlug()).isEqualTo(base);
        assertThat(service.createDefaultPack(title, "Two", false).getSlug()).isEqualTo(base + "-2");
        assertThat(service.createDefaultPack(title, "Three", false).getSlug()).isEqualTo(base + "-3");
    }

    @Test
    void aTitleWithNoLettersStillGetsASlug() {
        assertThat(service.createDefaultPack("!!!", "Just noise", false).getSlug()).startsWith("pack");
    }

    @Test
    void aTitleMustBeOneToSixtyCharacters() {
        for (String title : new String[] {null, "", "   ", "x".repeat(61)}) {
            assertFailsWith("VALIDATION_FAILED", () -> service.createDefaultPack(title, "Bad title", false));
        }
        assertThat(service.createDefaultPack("x".repeat(59) + word().charAt(0), "Long but fine", false)).isNotNull();
    }

    @Test
    void askingToUploadSavesTheClipAndReturnsASignedLink() {
        Pack pack = draft();

        ClipUpload upload = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "Get up. Do it. Now.", "video/mp4", SIZE);

        Clip clip = clips.findById(upload.clipId()).orElseThrow();
        String key = clip.getSourceKey();
        assertThat(clip.getStatus()).isEqualTo(ClipStatus.UPLOADING);
        assertThat(clip.getCaption()).isEqualTo("Get up. Do it. Now.");
        assertThat(key).matches("packs/" + pack.getId() + "/start/source-[0-9a-f-]{36}\\.mp4");
        assertThat(upload.uploadUrl().getPath()).isEqualTo("/" + key);
        assertThat(upload.headers()).containsEntry("Content-Type", "video/mp4");
        verify(media).presignUpload(eq(key), eq("video/mp4"), eq(SIZE));
    }

    @Test
    void anUploadCanKeepJustPartOfTheVideo() {
        Pack pack = draft();

        ClipUpload upload = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "Go.", "video/mp4", SIZE, new ClipTrim(30_000, 45_000));

        assertThat(clips.findById(upload.clipId()).orElseThrow().getTrim()).isEqualTo(new ClipTrim(30_000, 45_000));
    }

    @Test
    void uploadingAgainWithoutATrimKeepsTheWholeVideo() {
        Pack pack = draft();
        service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "Go.", "video/mp4", SIZE, new ClipTrim(0, 5_000));

        ClipUpload again = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "Go.", "video/mp4", SIZE);

        assertThat(clips.findById(again.clipId()).orElseThrow().getTrim()).isNull();
    }

    @Test
    void aTrimMustBeAPartOfUpToFifteenSeconds() {
        Pack pack = draft();

        for (ClipTrim trim : new ClipTrim[] {new ClipTrim(-1, 4_000), new ClipTrim(4_000, 4_000), new ClipTrim(9_000, 2_000),
                new ClipTrim(10_000, 25_001)}) {
            assertFailsWith("VALIDATION_FAILED",
                    () -> service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "Go.", "video/mp4", SIZE, trim));
        }
        assertThat(clips.findByPackIdOrderByRole(pack.getId())).isEmpty();
        assertThat(service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "Go.", "video/mp4", SIZE, new ClipTrim(10_000, 25_000)))
                .isNotNull();
    }

    @Test
    void uploadingTheSameRoleAgainReplacesTheClip() {
        Pack pack = draft();
        ClipUpload first = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.NAG, "Up.", "video/mp4", SIZE);
        completeAndWait(first.clipId());

        ClipUpload second = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.NAG, "Up. Now.", "video/quicktime", SIZE);

        assertThat(second.clipId()).isEqualTo(first.clipId());
        Clip clip = clips.findById(second.clipId()).orElseThrow();
        assertThat(clip.getStatus()).as("back to uploading").isEqualTo(ClipStatus.UPLOADING);
        assertThat(clip.getCaption()).isEqualTo("Up. Now.");
        assertThat(clip.getSourceKey()).endsWith(".mov");
        assertThat(clip.getVideoKey()).as("the old processed files are forgotten").isNull();
        assertThat(clips.findByPackIdOrderByRole(pack.getId())).hasSize(1);
    }

    @Test
    void aReplacementThatNeverReachesS3CannotCompleteWithTheOldVideo() {
        Pack pack = draft();
        ClipUpload first = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "Old line.", "video/mp4", SIZE);
        completeAndWait(first.clipId());
        String oldKey = clips.findById(first.clipId()).orElseThrow().getSourceKey();
        // Only the first upload ever reaches S3.
        when(media.sizeOf(anyString())).thenReturn(-1L);
        when(media.sizeOf(oldKey)).thenReturn(SIZE);

        service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "New line.", "video/mp4", SIZE);

        assertThat(clips.findById(first.clipId()).orElseThrow().getSourceKey()).as("same format, new key").isNotEqualTo(oldKey);
        assertFailsWith("UPLOAD_NOT_FOUND", () -> service.completeClipUpload(first.clipId(), ADMIN));
        assertThat(clips.findById(first.clipId()).orElseThrow().getStatus()).isEqualTo(ClipStatus.UPLOADING);
    }

    @Test
    void videosAndSoundsCanBeUploaded() {
        Pack pack = draft();

        for (String type : new String[] {null, "image/png", "video/webm", "application/pdf"}) {
            assertFailsWith("UNSUPPORTED_FILE_TYPE",
                    () -> service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "Go.", type, SIZE));
        }
        assertThat(clips.findByPackIdOrderByRole(pack.getId())).isEmpty();
        UUID memo = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.NAG, "Up.", "audio/mpeg", SIZE).clipId();
        assertThat(clips.findById(memo).orElseThrow().getSourceKey()).endsWith(".mp3");
    }


    @Test
    void uploadingToAPackThatDoesNotExistFails() {
        assertFailsWith("PACK_NOT_FOUND",
                () -> service.requestClipUpload(UUID.randomUUID(), ADMIN, ClipRole.START, "Go.", "video/mp4", SIZE));
    }

    @Test
    void someoneElsesPackLooksLikeNoPackAtAll() {
        Pack hypemans = draft();
        UUID stranger = users.save(new User()).getId();
        Pack theirs = service.createPack(users.save(new User()).getId(), "Theirs " + word(), "Not yours", false);
        UUID clipId = service.requestClipUpload(hypemans.getId(), ADMIN, ClipRole.START, "Go.", "video/mp4", SIZE).clipId();

        for (Pack pack : new Pack[] {hypemans, theirs}) {
            assertFailsWith("PACK_NOT_FOUND",
                    () -> service.requestClipUpload(pack.getId(), stranger, ClipRole.START, "Mine now.", "video/mp4", SIZE));
            assertFailsWith("PACK_NOT_FOUND", () -> service.editPack(pack.getId(), stranger, "Mine", "Mine", false));
        }
        assertFailsWith("PACK_NOT_FOUND", () -> service.completeClipUpload(clipId, stranger));
        assertFailsWith("PACK_NOT_FOUND", () -> service.editCaption(clipId, stranger, "Mine now."));
        assertFailsWith("PACK_NOT_FOUND", () -> service.requestClipUpload(theirs.getId(), ADMIN, ClipRole.START, "Go.", "video/mp4", SIZE));
        assertThat(clips.findByPackIdOrderByRole(theirs.getId())).isEmpty();
    }

    @Test
    void aUsersPackIsTheirsAndFree() {
        UUID owner = users.save(new User()).getId();

        Pack pack = service.createPack(owner, "  Gym yells  ", " Loud ", true);

        assertThat(pack.getOwnerUserId()).isEqualTo(owner);
        assertThat(pack.getOwnerName()).as("set when it's submitted").isNull();
        assertThat(pack.isFree()).isTrue();
        assertThat(pack.getStatus()).isEqualTo(PackStatus.DRAFT);
        assertThat(pack.getTitle()).isEqualTo("Gym yells");
    }

    @Test
    void aUsersPackChangesOnlyAsADraftOrAfterARejection() {
        UUID owner = users.save(new User()).getId();
        Pack pack = service.createPack(owner, "Study " + word(), "Focus", false);
        UUID clipId = service.requestClipUpload(pack.getId(), owner, ClipRole.START, "Read.", "video/mp4", SIZE).clipId();
        service.completeClipUpload(clipId, owner);

        for (PackStatus status : new PackStatus[] {PackStatus.IN_REVIEW, PackStatus.PUBLISHED, PackStatus.REMOVED}) {
            setStatus(pack, status);
            assertFailsWith("PACK_NOT_EDITABLE",
                    () -> service.requestClipUpload(pack.getId(), owner, ClipRole.NAG, "Up.", "video/mp4", SIZE));
            assertFailsWith("PACK_NOT_EDITABLE", () -> service.editPack(pack.getId(), owner, "Swapped", "Swapped", false));
            assertFailsWith("PACK_NOT_EDITABLE", () -> service.editCaption(clipId, owner, "Swapped."));
            assertFailsWith("PACK_NOT_EDITABLE", () -> service.completeClipUpload(clipId, owner));
        }

        setStatus(pack, PackStatus.REJECTED);
        assertThat(service.editCaption(clipId, owner, "Read it.").getCaption()).isEqualTo("Read it.");
        assertThat(service.requestClipUpload(pack.getId(), owner, ClipRole.NAG, "Up.", "video/mp4", SIZE)).isNotNull();
    }

    @Test
    void someoneCanHaveTenPacksOnTheGo() {
        UUID owner = users.save(new User()).getId();
        for (int i = 0; i < 10; i++) {
            service.createPack(owner, "Pack " + i + " " + word(), "Yells", false);
        }

        assertFailsWith("LIMIT_REACHED", () -> service.createPack(owner, "Eleventh " + word(), "Yells", false));
    }

    @Test
    void someoneCanHaveThreePacksWaitingForReview() {
        UUID owner = users.save(new User()).getId();
        for (int i = 0; i < 3; i++) {
            setStatus(service.createPack(owner, "Waiting " + i + " " + word(), "Yells", false), PackStatus.IN_REVIEW);
        }
        Pack fourth = readyPackOf(owner);

        assertFailsWith("LIMIT_REACHED", () -> service.submit(fourth.getId(), owner, "Sam", true));
    }

    @Test
    void someoneCanHaveTenPacksInTheStore() {
        UUID owner = users.save(new User()).getId();
        for (int i = 0; i < 10; i++) {
            setStatus(service.createPack(owner, "Live " + i + " " + word(), "Yells", false), PackStatus.PUBLISHED);
        }
        Pack eleventh = readyPackOf(owner);

        assertFailsWith("LIMIT_REACHED", () -> service.submit(eleventh.getId(), owner, "Sam", true));
        setStatus(packs.findByOwnerUserIdOrderByCreatedAtDesc(owner).getLast(), PackStatus.REMOVED);
        assertThat(service.submit(eleventh.getId(), owner, "Sam", true).getStatus()).isEqualTo(PackStatus.IN_REVIEW);
    }

    @Test
    void someoneCanUploadTwentyClipsADay() {
        UUID owner = users.save(new User()).getId();
        Pack pack = service.createPack(owner, "Busy " + word(), "Yells", false);
        for (int i = 0; i < 20; i++) {
            service.requestClipUpload(pack.getId(), owner, ClipRole.values()[i % 4], "Take " + i, "video/mp4", SIZE);
        }

        assertFailsWith("LIMIT_REACHED", () -> service.requestClipUpload(pack.getId(), owner, ClipRole.START, "Again", "video/mp4", SIZE));
        jdbc.update("UPDATE clip_uploads SET created_at = now() - interval '25 hours' WHERE user_id = ?", owner);
        assertThat(service.requestClipUpload(pack.getId(), owner, ClipRole.START, "Next day", "video/mp4", SIZE)).isNotNull();
    }

    @Test
    void someoneCanUploadTwoGigabytesAMonth() {
        UUID owner = users.save(new User()).getId();
        Pack pack = service.createPack(owner, "Heavy " + word(), "Yells", false);
        long almostAll = 2L * 1024 * 1024 * 1024 - 100L * 1024 * 1024;
        String log = "INSERT INTO clip_uploads (id, user_id, size_bytes, created_at) VALUES (?, ?, ?, now() - ?::interval)";
        jdbc.update(log, UUID.randomUUID(), owner, almostAll, "10 days");
        jdbc.update(log, UUID.randomUUID(), owner, almostAll, "31 days");

        assertFailsWith("LIMIT_REACHED",
                () -> service.requestClipUpload(pack.getId(), owner, ClipRole.START, "Big", "video/mp4", 150L * 1024 * 1024));
        assertThat(service.requestClipUpload(pack.getId(), owner, ClipRole.START, "Small", "video/mp4", 50L * 1024 * 1024))
                .as("what's left still fits, and last month's doesn't count").isNotNull();
    }

    @Test
    void hypemansUploadsArentLimited() {
        Pack pack = draft();
        for (int i = 0; i < 25; i++) {
            service.requestClipUpload(pack.getId(), ADMIN, ClipRole.values()[i % 4], "Take " + i, "video/mp4", SIZE);
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM clip_uploads WHERE user_id = ?", Integer.class, ADMIN)).isZero();
    }

    @Test
    void aPulledPackCannotTakeNewClips() {
        Pack pack = service.remove(publishedPack().getId());

        assertFailsWith("PACK_NOT_EDITABLE",
                () -> service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "Sneaky.", "video/mp4", SIZE));
    }

    @Test
    void aLivePacksNewVideoWaitsBesideTheCurrentOneThenSwapsIn() {
        Pack pack = publishedPack();
        Clip before = clips.findByPackIdAndRole(pack.getId(), ClipRole.NAG).orElseThrow();

        UUID clipId = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.NAG, "Ignored on a live pack", "video/mp4", SIZE,
                new ClipTrim(1_000, 6_000)).clipId();

        Clip waiting = clips.findById(clipId).orElseThrow();
        assertThat(waiting.getStatus()).as("the live clip stays live").isEqualTo(ClipStatus.READY);
        assertThat(waiting.getVideoKey()).isEqualTo(before.getVideoKey());
        assertThat(waiting.getCaption()).isEqualTo(before.getCaption());
        assertThat(waiting.getPendingStatus()).isEqualTo(ClipStatus.UPLOADING);
        assertThat(waiting.getPendingSourceKey()).isNotEqualTo(before.getSourceKey());

        service.completeClipUpload(clipId, Pack.HYPEMAN);
        Clip swapped = waitUntilReplaced(clipId);

        assertThat(swapped.getPendingStatus()).isNull();
        assertThat(swapped.getStatus()).isEqualTo(ClipStatus.READY);
        assertThat(swapped.getVideoKey()).isNotEqualTo(before.getVideoKey());
        assertThat(swapped.getSourceKey()).isEqualTo(waiting.getPendingSourceKey());
        assertThat(swapped.getTrim()).isEqualTo(new ClipTrim(1_000, 6_000));
        assertThat(packs.findById(pack.getId()).orElseThrow().getContentVersion()).isEqualTo(pack.getContentVersion() + 1);
    }

    @Test
    void aFailedReplacementLeavesTheLiveClipAsItWas() {
        Pack pack = publishedPack();
        Clip before = clips.findByPackIdAndRole(pack.getId(), ClipRole.START).orElseThrow();
        when(transcoder.probe(any())).thenReturn(new Probe(16_200, true, true));

        UUID clipId = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "Go.", "video/mp4", SIZE).clipId();
        service.completeClipUpload(clipId, Pack.HYPEMAN);
        Clip after = waitUntilReplaced(clipId);

        assertThat(after.getPendingStatus()).isEqualTo(ClipStatus.FAILED);
        assertThat(after.getPendingFailureReason()).isEqualTo("Clips can be up to 15 seconds; this one is 16.");
        assertThat(after.getStatus()).isEqualTo(ClipStatus.READY);
        assertThat(after.getVideoKey()).isEqualTo(before.getVideoKey());
        assertThat(packs.findById(pack.getId()).orElseThrow().getContentVersion()).isEqualTo(pack.getContentVersion());
    }

    @Test
    void editingALivePacksDetailsMovesItsVersionOn() {
        Pack pack = publishedPack();

        Pack edited = service.editPack(pack.getId(), Pack.HYPEMAN, "  Coach Pro  ", " Louder ", true);

        assertThat(edited.getTitle()).isEqualTo("Coach Pro");
        assertThat(edited.getDescription()).isEqualTo("Louder");
        assertThat(edited.isExplicit()).isTrue();
        assertThat(edited.getSlug()).as("the slug stays").isEqualTo(pack.getSlug());
        assertThat(edited.isFree()).isTrue();
        assertThat(edited.getContentVersion()).isEqualTo(pack.getContentVersion() + 1);
    }

    @Test
    void editingALineMovesThePacksVersionOn() {
        Pack pack = publishedPack();
        Clip clip = clips.findByPackIdAndRole(pack.getId(), ClipRole.CONGRATS).orElseThrow();

        service.editCaption(clip.getId(), Pack.HYPEMAN, "  That's it!  ");

        assertThat(clips.findById(clip.getId()).orElseThrow().getCaption()).isEqualTo("That's it!");
        assertThat(packs.findById(pack.getId()).orElseThrow().getContentVersion()).isEqualTo(pack.getContentVersion() + 1);
        assertFailsWith("VALIDATION_FAILED", () -> service.editCaption(clip.getId(), Pack.HYPEMAN, " "));
        assertFailsWith("VALIDATION_FAILED", () -> service.editCaption(clip.getId(), Pack.HYPEMAN, "x".repeat(121)));
    }

    @Test
    void aPulledPackCannotBeEdited() {
        Pack pack = service.remove(publishedPack().getId());
        Clip clip = clips.findByPackIdAndRole(pack.getId(), ClipRole.START).orElseThrow();

        assertFailsWith("PACK_NOT_EDITABLE", () -> service.editPack(pack.getId(), Pack.HYPEMAN, "New", "New", false));
        assertFailsWith("PACK_NOT_EDITABLE", () -> service.editCaption(clip.getId(), Pack.HYPEMAN, "New"));
    }

    @Test
    void editedDetailsAreChecked() {
        Pack pack = draft();

        assertFailsWith("VALIDATION_FAILED", () -> service.editPack(pack.getId(), Pack.HYPEMAN, " ", "Fine", false));
        assertFailsWith("VALIDATION_FAILED", () -> service.editPack(pack.getId(), Pack.HYPEMAN, "x".repeat(61), "Fine", false));
        assertFailsWith("PACK_NOT_FOUND", () -> service.editPack(UUID.randomUUID(), Pack.HYPEMAN, "Fine", "Fine", false));
    }

    @Test
    void aCaptionMustBeOneToOneHundredTwentyCharacters() {
        Pack pack = draft();

        assertFailsWith("VALIDATION_FAILED",
                () -> service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "   ", "video/mp4", SIZE));
        assertFailsWith("VALIDATION_FAILED",
                () -> service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, null, "video/mp4", SIZE));
        assertFailsWith("VALIDATION_FAILED",
                () -> service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "x".repeat(121), "video/mp4", SIZE));
        assertThat(clips.findByPackIdOrderByRole(pack.getId())).isEmpty();

        UUID clipId = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "  Get up.  ", "video/mp4", SIZE).clipId();
        assertThat(clips.findById(clipId).orElseThrow().getCaption()).isEqualTo("Get up.");
    }

    @Test
    void finishingAnUploadProcessesTheClipIntoFilesBesideTheOriginal() {
        Pack pack = draft();
        UUID clipId = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.CONGRATS, "Yes!", "video/quicktime", SIZE).clipId();
        String sourceKey = clips.findById(clipId).orElseThrow().getSourceKey();
        String attempt = sourceKey.substring(sourceKey.lastIndexOf("source-") + "source-".length(), sourceKey.lastIndexOf('.'));
        String folder = "packs/" + pack.getId() + "/congrats/";

        assertThat(service.completeClipUpload(clipId, Pack.HYPEMAN).getStatus()).isEqualTo(ClipStatus.PROCESSING);
        Clip clip = waitUntilProcessed(clipId);

        assertThat(clip.getStatus()).isEqualTo(ClipStatus.READY);
        assertThat(clip.getVideoKey()).isEqualTo(folder + "video-" + attempt + ".mp4");
        assertThat(clip.getAudioKey()).isEqualTo(folder + "audio-" + attempt + ".m4a");
        assertThat(clip.getAlarmKey()).isEqualTo(folder + "alarm-" + attempt + ".caf");
        assertThat(clip.getThumbKey()).isEqualTo(folder + "thumb-" + attempt + ".jpg");
        assertThat(clip.getDurationMs()).isEqualTo(4_200);
        verify(media).download(eq(sourceKey), any());
        verify(media).upload(eq(clip.getVideoKey()), eq(Path.of("video.mp4")), eq("video/mp4"));
        verify(media).upload(eq(clip.getAlarmKey()), eq(Path.of("alarm.caf")), eq("audio/x-caf"));
    }

    @Test
    void aClipOverFifteenSecondsFailsWithTheReason() {
        when(transcoder.probe(any())).thenReturn(new Probe(16_200, true, true));

        Clip clip = processedClip();

        assertThat(clip.getStatus()).isEqualTo(ClipStatus.FAILED);
        assertThat(clip.getFailureReason()).isEqualTo("Clips can be up to 15 seconds; this one is 16.");
        assertThat(clip.getVideoKey()).isNull();
    }

    @Test
    void aTrimmedClipKeepsOnlyItsPartOfALongerVideo() {
        when(transcoder.probe(any())).thenReturn(new Probe(60_000, true, true));

        Clip clip = processedClip(new ClipTrim(30_000, 45_000));

        assertThat(clip.getStatus()).isEqualTo(ClipStatus.READY);
        assertThat(clip.getDurationMs()).isEqualTo(15_000);
        verify(transcoder).transcode(any(), any(), eq(30_000L), eq(15_000L), any());
    }

    @Test
    void aTrimPastTheEndStopsWhereTheVideoDoes() {
        when(transcoder.probe(any())).thenReturn(new Probe(60_000, true, true));

        Clip clip = processedClip(new ClipTrim(50_000, 65_000));

        assertThat(clip.getDurationMs()).isEqualTo(10_000);
        verify(transcoder).transcode(any(), any(), eq(50_000L), eq(10_000L), any());
    }

    @Test
    void aTrimThatStartsAfterTheVideoEndsFails() {
        when(transcoder.probe(any())).thenReturn(new Probe(20_000, true, true));

        Clip clip = processedClip(new ClipTrim(25_000, 30_000));

        assertThat(clip.getStatus()).isEqualTo(ClipStatus.FAILED);
        assertThat(clip.getFailureReason()).isEqualTo("The part to keep starts after the video ends. Choose it again.");
    }

    @Test
    void aVideoToTrimCanBeUpToThreeMinutes() {
        when(transcoder.probe(any())).thenReturn(new Probe(200_000, true, true));

        Clip clip = processedClip(new ClipTrim(0, 10_000));

        assertThat(clip.getStatus()).isEqualTo(ClipStatus.FAILED);
        assertThat(clip.getFailureReason()).isEqualTo("Videos to trim can be up to 3 minutes; this one is 3:20.");
    }

    @Test
    void retryingATrimmedClipCutsTheSamePart() {
        when(transcoder.probe(any())).thenReturn(new Probe(60_000, true, true));
        when(transcoder.transcode(any(), any(), anyLong(), anyLong(), any()))
                .thenThrow(new RuntimeException("disk full"))
                .thenReturn(new Outputs(Path.of("video.mp4"), Path.of("audio.m4a"), Path.of("alarm.caf"), Path.of("thumb.jpg")));
        Clip failed = processedClip(new ClipTrim(5_000, 12_000));
        assertThat(failed.getStatus()).isEqualTo(ClipStatus.FAILED);

        Clip retried = completeAndWait(failed.getId());

        assertThat(retried.getStatus()).isEqualTo(ClipStatus.READY);
        verify(transcoder, times(2)).transcode(any(), any(), eq(5_000L), eq(7_000L), any());
    }

    @Test
    void anUploadsEditsReachProcessing() {
        VideoEdits edits = new VideoEdits(new VideoEdits.Crop(0.2, 0, 0.6, 1), 90, false, 700, 2.0);

        UUID clipId = service.requestClipUpload(draft().getId(), ADMIN, ClipRole.START, "Go.", "video/mp4", SIZE, null, edits).clipId();
        Clip clip = completeAndWait(clipId);

        assertThat(clip.getEdits()).isEqualTo(edits);
        verify(transcoder).transcode(any(), any(), eq(0L), eq(4_200L), eq(edits));
    }

    @Test
    void noEditsAtAllAreStoredAsNone() {
        UUID clipId = service.requestClipUpload(draft().getId(), ADMIN, ClipRole.START, "Go.", "video/mp4", SIZE, null,
                new VideoEdits(null, 0, false, null, 0.0)).clipId();

        assertThat(clips.findById(clipId).orElseThrow().getEdits()).isNull();
    }

    @Test
    void badEditsAreRefused() {
        Pack pack = draft();

        for (VideoEdits edits : new VideoEdits[] {
                new VideoEdits(null, 45, null, null, null),
                new VideoEdits(null, null, null, null, 9.0),
                new VideoEdits(new VideoEdits.Crop(0.6, 0, 0.6, 1), null, null, null, null),
                new VideoEdits(new VideoEdits.Crop(0, 0, 0.05, 1), null, null, null, null),
                new VideoEdits(null, null, null, -1, null)}) {
            assertFailsWith("VALIDATION_FAILED",
                    () -> service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "Go.", "video/mp4", SIZE, null, edits));
        }
    }

    @Test
    void aReplacementsEditsSwapInWithIt() {
        Pack pack = publishedPack();
        VideoEdits edits = new VideoEdits(null, 180, true, null, null);

        UUID clipId = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.REMINDER, "x", "video/mp4", SIZE, null, edits).clipId();
        assertThat(clips.findById(clipId).orElseThrow().getEdits()).as("the live clip keeps its own until the swap").isNull();
        service.completeClipUpload(clipId, Pack.HYPEMAN);

        assertThat(waitUntilReplaced(clipId).getEdits()).isEqualTo(edits);
    }

    @Test
    void aSoundOnlyClipIsShownOnTheHazardStill() {
        when(transcoder.probe(any())).thenReturn(new Probe(4_200, false, true));

        Clip clip = processedClip();

        assertThat(clip.getStatus()).isEqualTo(ClipStatus.READY);
        ArgumentCaptor<Path> still = ArgumentCaptor.forClass(Path.class);
        verify(transcoder).transcodeSoundOnly(any(), any(), eq(0L), eq(4_200L), still.capture(), any());
        assertThat(still.getValue().getFileName().toString()).isEqualTo("still");
    }

    @Test
    void aSoundOnlyClipIsShownOnItsPacksCover() {
        when(transcoder.probe(any())).thenReturn(new Probe(4_200, false, true));
        Pack pack = draft();
        jdbc.update("UPDATE packs SET photo_key = 'packs/cover.jpg' WHERE id = ?", pack.getId());

        UUID clipId = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "Go.", "audio/mp4", SIZE).clipId();
        assertThat(completeAndWait(clipId).getStatus()).isEqualTo(ClipStatus.READY);

        verify(media).download(eq("packs/cover.jpg"), any());
    }

    @Test
    void aFileWithNeitherSoundNorVideoFails() {
        when(transcoder.probe(any())).thenReturn(new Probe(4_200, false, false));

        assertThat(processedClip().getFailureReason()).isEqualTo("That file has no sound or video. Upload a video or an audio file.");
    }

    @Test
    void aSilentClipFails() {
        when(transcoder.probe(any())).thenReturn(new Probe(4_200, true, false));

        assertThat(processedClip().getFailureReason()).isEqualTo("That video has no sound. A clip needs someone yelling in it.");
    }

    @Test
    void aVideoFfmpegCannotConvertFailsWithItsReason() {
        when(transcoder.transcode(any(), any(), anyLong(), anyLong(), any())).thenThrow(new TranscodeException("We couldn't convert that video.", null));

        assertThat(processedClip().getFailureReason()).isEqualTo("We couldn't convert that video.");
    }

    @Test
    void aFailureOnOurSideCanBeRetriedByCompletingAgain() {
        doThrow(new ApplicationException("MEDIA_UNAVAILABLE", "S3 is down")).when(media).download(anyString(), any());
        Clip failed = processedClip();
        assertThat(failed.getStatus()).isEqualTo(ClipStatus.FAILED);
        assertThat(failed.getFailureReason()).startsWith("Processing failed on our side");

        doNothing().when(media).download(anyString(), any());
        Clip retried = completeAndWait(failed.getId());

        assertThat(retried.getStatus()).isEqualTo(ClipStatus.READY);
        assertThat(retried.getFailureReason()).isNull();
    }

    @Test
    void completingAReadyClipAgainChangesNothing() {
        Clip ready = processedClip();

        Clip again = service.completeClipUpload(ready.getId(), ADMIN);

        assertThat(again.getStatus()).isEqualTo(ClipStatus.READY);
        assertThat(again.getVideoKey()).isEqualTo(ready.getVideoKey());
    }

    @Test
    void aResultForAReplacedUploadIsDropped() {
        Pack pack = draft();
        UUID clipId = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "Old.", "video/mp4", SIZE).clipId();
        String oldKey = clips.findById(clipId).orElseThrow().getSourceKey();
        service.requestClipUpload(pack.getId(), ADMIN, ClipRole.START, "New.", "video/mp4", SIZE);

        processor.process(clipId, oldKey, null, null);

        Clip clip = clips.findById(clipId).orElseThrow();
        assertThat(clip.getStatus()).isEqualTo(ClipStatus.UPLOADING);
        assertThat(clip.getSourceKey()).isNotEqualTo(oldKey);
        assertThat(clip.getVideoKey()).isNull();
    }

    @Test
    void finishingAnUploadThatNeverReachedS3Fails() {
        Pack pack = draft();
        UUID clipId = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.REMINDER, "Time.", "video/mp4", SIZE).clipId();
        when(media.sizeOf(anyString())).thenReturn(-1L);

        assertFailsWith("UPLOAD_NOT_FOUND", () -> service.completeClipUpload(clipId, Pack.HYPEMAN));
        assertThat(clips.findById(clipId).orElseThrow().getStatus()).isEqualTo(ClipStatus.UPLOADING);
    }

    @Test
    void finishingAnUnknownClipFails() {
        assertFailsWith("CLIP_NOT_FOUND", () -> service.completeClipUpload(UUID.randomUUID(), ADMIN));
    }

    @Test
    void aPackNeedsAllFourClipsReadyToPublish() {
        Pack pack = draft();
        for (ClipRole role : new ClipRole[] {ClipRole.START, ClipRole.REMINDER, ClipRole.NAG}) {
            readyClip(pack, role);
        }
        UUID congrats = service.requestClipUpload(pack.getId(), ADMIN, ClipRole.CONGRATS, "Yes!", "video/mp4", SIZE).clipId();

        assertFailsWith("PACK_CLIPS_NOT_READY", () -> service.publish(pack.getId()));

        completeAndWait(congrats);
        assertThat(service.publish(pack.getId()).getStatus()).isEqualTo(PackStatus.PUBLISHED);
        assertThat(packs.findById(pack.getId()).orElseThrow().getStatus()).isEqualTo(PackStatus.PUBLISHED);
    }

    @Test
    void aPackCanOnlyBePublishedOnce() {
        Pack pack = publishedPack();

        assertFailsWith("PACK_NOT_EDITABLE", () -> service.publish(pack.getId()));
    }

    @Test
    void theAdminSeesEveryPackNewestFirstWithItsClips() {
        Pack published = publishedPack();
        Pack draft = draft();

        assertThat(service.allPacks()).extracting(entry -> entry.pack().getId())
                .containsSubsequence(draft.getId(), published.getId());
        assertThat(service.pack(published.getId()).clips()).extracting(Clip::getRole).containsExactly(ClipRole.values());
        assertThat(service.pack(draft.getId()).clips()).isEmpty();
        assertFailsWith("PACK_NOT_FOUND", () -> service.pack(UUID.randomUUID()));
    }

    @Test
    void publishingAPackThatDoesNotExistFails() {
        assertFailsWith("PACK_NOT_FOUND", () -> service.publish(UUID.randomUUID()));
    }

    @Test
    void theStoreListsOnlyPublishedPacks() {
        Pack published = publishedPack();
        Pack draft = draft();

        assertThat(service.published())
                .extracting(Pack::getId)
                .contains(published.getId())
                .doesNotContain(draft.getId());
        assertThat(service.published()).allMatch(pack -> pack.getStatus() == PackStatus.PUBLISHED);
    }

    @Test
    void aLivePackCanBePulledFromTheStore() {
        Pack pack = publishedPack();

        assertThat(service.remove(pack.getId()).getStatus()).isEqualTo(PackStatus.REMOVED);

        assertThat(packs.findById(pack.getId()).orElseThrow().getStatus()).isEqualTo(PackStatus.REMOVED);
        assertThat(service.published()).extracting(Pack::getId).doesNotContain(pack.getId());
        assertThat(service.allPacks()).extracting(entry -> entry.pack().getId()).contains(pack.getId());
    }

    @Test
    void onlyALivePackCanBePulled() {
        Pack pulled = service.remove(publishedPack().getId());

        assertFailsWith("PACK_NOT_LIVE", () -> service.remove(draft().getId()));
        assertFailsWith("PACK_NOT_LIVE", () -> service.remove(pulled.getId()));
        assertFailsWith("PACK_NOT_FOUND", () -> service.remove(UUID.randomUUID()));
    }

    @Test
    void aPulledFreePackDownloadsForNobody() {
        Pack pulled = service.remove(publishedPack().getId());

        assertFailsWith("PACK_NOT_FOUND", () -> service.media(pulled.getId(), UUID.randomUUID(), null));
    }

    @Test
    void aPulledPackCannotBePublishedAgain() {
        Pack pulled = service.remove(publishedPack().getId());

        assertFailsWith("PACK_NOT_EDITABLE", () -> service.publish(pulled.getId()));
    }

    /** A draft of the owner's with all four clips ready, ready to submit. */
    private Pack readyPackOf(UUID owner) {
        Pack pack = service.createPack(owner, "Ready " + word(), "Yells", false);
        for (ClipRole role : ClipRole.values()) {
            UUID clipId = service.requestClipUpload(pack.getId(), owner, role, "Line for " + role, "video/mp4", SIZE).clipId();
            service.completeClipUpload(clipId, owner);
            assertThat(waitUntilProcessed(clipId).getStatus()).isEqualTo(ClipStatus.READY);
        }
        return pack;
    }

    private void setStatus(Pack pack, PackStatus status) {
        jdbc.update("UPDATE packs SET status = ? WHERE id = ?", status.name(), pack.getId());
    }

    private Pack draft() {
        return service.createDefaultPack("Coach " + word(), "Yells at you", false);
    }

    private Pack publishedPack() {
        Pack pack = draft();
        for (ClipRole role : ClipRole.values()) {
            readyClip(pack, role);
        }
        return service.publish(pack.getId());
    }

    private void readyClip(Pack pack, ClipRole role) {
        UUID clipId = service.requestClipUpload(pack.getId(), ADMIN, role, "Line for " + role, "video/mp4", SIZE).clipId();
        assertThat(completeAndWait(clipId).getStatus()).isEqualTo(ClipStatus.READY);
    }

    /** A START clip in a new draft, uploaded and through processing, however that went. */
    private Clip processedClip() {
        return processedClip(null);
    }

    private Clip processedClip(ClipTrim trim) {
        UUID clipId = service.requestClipUpload(draft().getId(), ADMIN, ClipRole.START, "Go.", "video/mp4", SIZE, trim).clipId();
        return completeAndWait(clipId);
    }

    private Clip completeAndWait(UUID clipId) {
        service.completeClipUpload(clipId, Pack.HYPEMAN);
        return waitUntilProcessed(clipId);
    }

    private Clip waitUntilReplaced(UUID clipId) {
        return await().atMost(Duration.ofSeconds(10))
                .until(() -> clips.findById(clipId).orElseThrow(), clip -> clip.getPendingStatus() != ClipStatus.PROCESSING);
    }

    private Clip waitUntilProcessed(UUID clipId) {
        return await().atMost(Duration.ofSeconds(10))
                .until(() -> clips.findById(clipId).orElseThrow(), clip -> clip.getStatus() != ClipStatus.PROCESSING);
    }

    private static String word() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private static void assertFailsWith(String code, ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(ApplicationException.class)
                .extracting(e -> ((ApplicationException) e).code())
                .isEqualTo(code);
    }
}
