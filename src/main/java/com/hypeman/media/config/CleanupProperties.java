package com.hypeman.media.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The daily storage cleanup.
 *
 * @param delete false (the default) only logs what it would delete; true deletes, from HYPEMAN_MEDIA_CLEANUP_DELETE
 * @param grace  how long an unused file, or a taken-down pack's files, stay before they go
 */
@ConfigurationProperties("hypeman.media.cleanup")
public record CleanupProperties(boolean delete, Duration grace) {

    public CleanupProperties {
        grace = grace == null ? Duration.ofDays(30) : grace;
    }
}
