package com.hypeman.pack.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hypeman.TestcontainersConfiguration;
import com.hypeman.media.config.CleanupProperties;
import com.hypeman.media.config.MediaProperties;
import com.hypeman.media.service.MediaStorage;
import com.hypeman.media.service.MediaStorage.StoredFile;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The daily cleanup against real Postgres, with S3 mocked: which files count as unused, and that it only deletes when told. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("local")
class MediaCleanupTests {

    private static final Instant OLD = Instant.now().minus(Duration.ofDays(40));
    private static final Instant NEW = Instant.now().minus(Duration.ofDays(2));

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    Clock clock;

    @Autowired
    MediaProperties media;

    @MockitoBean
    MediaStorage storage;

    private String folder;
    private UUID livePack;
    private UUID oldTakedown;
    private UUID newTakedown;

    @BeforeEach
    void packsAndFiles() {
        folder = "packs/" + UUID.randomUUID() + "/";
        livePack = pack(null);
        oldTakedown = pack(Instant.now().minus(Duration.ofDays(31)));
        newTakedown = pack(Instant.now().minus(Duration.ofDays(3)));
        clip(livePack, "START", folder + "live-video.mp4", folder + "live-pending.mov");
        clip(oldTakedown, "START", folder + "old-takedown-video.mp4", null);
        clip(newTakedown, "START", folder + "new-takedown-video.mp4", null);
        jdbc.update("UPDATE packs SET photo_key = ? WHERE id = ?", folder + "cover.jpg", livePack);
        when(storage.list(anyString())).thenReturn(List.of(
                new StoredFile(folder + "live-video.mp4", OLD, 10),
                new StoredFile(folder + "live-pending.mov", OLD, 10),
                new StoredFile(folder + "cover.jpg", OLD, 10),
                new StoredFile(folder + "replaced-video.mp4", OLD, 10),
                new StoredFile(folder + "just-uploaded.mov", NEW, 10),
                new StoredFile(folder + "old-takedown-video.mp4", OLD, 10),
                new StoredFile(folder + "new-takedown-video.mp4", OLD, 10)));
    }

    @Test
    void onlyOldFilesNothingUsesAreUnused() {
        MediaCleanup.Result result = cleanup(false).run();

        assertThat(result.unused()).containsExactlyInAnyOrder(folder + "replaced-video.mp4", folder + "old-takedown-video.mp4");
        assertThat(result.deleted()).isFalse();
        verify(storage, never()).delete(anyString());
    }

    @Test
    void itDeletesThemOnlyWhenTold() {
        MediaCleanup.Result result = cleanup(true).run();

        assertThat(result.deleted()).isTrue();
        verify(storage).delete(folder + "replaced-video.mp4");
        verify(storage).delete(folder + "old-takedown-video.mp4");
        verify(storage, never()).delete(folder + "live-video.mp4");
        verify(storage, never()).delete(folder + "just-uploaded.mov");
        verify(storage, never()).delete(folder + "new-takedown-video.mp4");
    }

    private MediaCleanup cleanup(boolean delete) {
        return new MediaCleanup(storage, jdbc, new CleanupProperties(delete, Duration.ofDays(30)), clock, media);
    }

    private UUID pack(Instant takenDownAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO packs (id, slug, title, description, is_free, is_explicit, status, owner_user_id, taken_down_at)
                VALUES (?, ?, 'Pack', 'Yells', true, false, ?, '00000000-0000-7000-8000-000000000001', ?)""",
                id, "cleanup-" + id, takenDownAt == null ? "PUBLISHED" : "REMOVED",
                takenDownAt == null ? null : java.sql.Timestamp.from(takenDownAt));
        return id;
    }

    private void clip(UUID pack, String role, String videoKey, String pendingKey) {
        jdbc.update("""
                INSERT INTO clips (id, pack_id, role, caption, video_key, pending_source_key, status)
                VALUES (?, ?, ?, 'Go', ?, ?, 'READY')""", UUID.randomUUID(), pack, role, videoKey, pendingKey);
    }
}
