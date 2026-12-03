package com.hypeman.pack.service;

import com.hypeman.media.config.CleanupProperties;
import com.hypeman.media.config.MediaProperties;
import com.hypeman.media.service.MediaStorage;
import com.hypeman.media.service.MediaStorage.StoredFile;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Once a day, deletes pack media nothing uses any more: replaced originals and processed files, deleted packs' files,
 * and a taken-down pack's files once its grace period is over. Only files older than the grace period go, so nothing
 * mid-upload or mid-processing is touched. Until HYPEMAN_MEDIA_CLEANUP_DELETE is true it only logs what it would delete.
 */
@Service
@EnableConfigurationProperties(CleanupProperties.class)
public class MediaCleanup {

    private static final Logger log = LoggerFactory.getLogger(MediaCleanup.class);
    static final String PREFIX = "packs/";

    private final MediaStorage storage;
    private final JdbcTemplate jdbc;
    private final CleanupProperties properties;
    private final Clock clock;
    private final String bucket;

    MediaCleanup(MediaStorage storage, JdbcTemplate jdbc, CleanupProperties properties, Clock clock,
                 MediaProperties media) {
        this.storage = storage;
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
        this.bucket = media.bucket();
    }

    @Scheduled(cron = "0 0 4 * * *", zone = "Asia/Tokyo")
    void daily() {
        if (!StringUtils.hasText(bucket)) {
            return;
        }
        try {
            run();
        } catch (RuntimeException e) {
            log.error("The storage cleanup failed; it tries again tomorrow", e);
        }
    }

    /** One pass. Returns what's unused and old enough, deleted or (by default) only logged. */
    public Result run() {
        Instant cutoff = clock.instant().minus(properties.grace());
        Set<String> used = used(cutoff);
        List<StoredFile> unused = storage.list(PREFIX).stream()
                .filter(file -> !used.contains(file.key()) && file.lastModified().isBefore(cutoff))
                .toList();
        long bytes = unused.stream().mapToLong(StoredFile::sizeBytes).sum();
        if (properties.delete()) {
            unused.forEach(file -> storage.delete(file.key()));
            log.info("Storage cleanup deleted {} unused files ({} MB)", unused.size(), bytes / 1024 / 1024);
        } else {
            unused.forEach(file -> log.info("Storage cleanup would delete {}", file.key()));
            log.info("Storage cleanup would delete {} unused files ({} MB); set HYPEMAN_MEDIA_CLEANUP_DELETE=true to delete them",
                    unused.size(), bytes / 1024 / 1024);
        }
        return new Result(unused.stream().map(StoredFile::key).toList(), properties.delete());
    }

    /** Every key a pack or clip still uses; a pack taken down before the cutoff no longer counts. */
    private Set<String> used(Instant cutoff) {
        Timestamp before = Timestamp.from(cutoff);
        Set<String> keys = new HashSet<>(jdbc.queryForList("""
                SELECT key FROM clips c
                JOIN packs p ON p.id = c.pack_id
                CROSS JOIN LATERAL unnest(ARRAY[c.source_key, c.video_key, c.audio_key, c.alarm_key, c.thumb_key,
                                                c.pending_source_key]) AS key
                WHERE key IS NOT NULL AND (p.taken_down_at IS NULL OR p.taken_down_at > ?)""", String.class, before));
        keys.addAll(jdbc.queryForList("""
                SELECT photo_key FROM packs
                WHERE photo_key IS NOT NULL AND (taken_down_at IS NULL OR taken_down_at > ?)""", String.class, before));
        return keys;
    }

    /** @param deleted false when it only logged them */
    public record Result(List<String> unused, boolean deleted) {
    }
}
