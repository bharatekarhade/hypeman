package com.hypeman.pack.model;

import com.hypeman.media.model.VideoEdits;
import com.hypeman.media.model.VideoEditsConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * One pack's clip for one role. The uploader's original sits at sourceKey; processing fills in the video, audio, alarm
 * sound and thumbnail, or sets FAILED with a reason. A trim keeps only part of the original.
 */
@Entity
@Table(name = "clips")
public class Clip {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    private UUID packId;

    @Enumerated(EnumType.STRING)
    private ClipRole role;

    private String caption;

    private String sourceKey;

    private Integer trimStartMs;

    private Integer trimEndMs;

    @Convert(converter = VideoEditsConverter.class)
    @JdbcTypeCode(SqlTypes.JSON)
    private VideoEdits edits;

    /** A replacement video for a live pack's clip, processed while the current one stays live. */
    private String pendingSourceKey;

    private Integer pendingTrimStartMs;

    private Integer pendingTrimEndMs;

    @Enumerated(EnumType.STRING)
    private ClipStatus pendingStatus;

    private String pendingFailureReason;

    @Convert(converter = VideoEditsConverter.class)
    @JdbcTypeCode(SqlTypes.JSON)
    private VideoEdits pendingEdits;

    private String videoKey;

    private String audioKey;

    private String alarmKey;

    private String thumbKey;

    private Integer durationMs;

    @Enumerated(EnumType.STRING)
    private ClipStatus status = ClipStatus.UPLOADING;

    private String failureReason;

    @Column(insertable = false, updatable = false)
    private Instant createdAt;

    @Column(insertable = false, updatable = false)
    private Instant updatedAt;

    protected Clip() {
    }

    /** @param caption the spoken line, shown on screen while the clip plays */
    public Clip(UUID packId, ClipRole role, String caption) {
        this.packId = packId;
        this.role = role;
        this.caption = caption;
    }

    public UUID getId() {
        return id;
    }

    public UUID getPackId() {
        return packId;
    }

    public ClipRole getRole() {
        return role;
    }

    public String getCaption() {
        return caption;
    }

    public void updateCaption(String caption) {
        this.caption = caption;
    }

    public String getSourceKey() {
        return sourceKey;
    }

    /** The part of the original to keep, or null for all of it. */
    public ClipTrim getTrim() {
        return trimStartMs == null ? null : new ClipTrim(trimStartMs, trimEndMs);
    }

    public String getVideoKey() {
        return videoKey;
    }

    public String getAudioKey() {
        return audioKey;
    }

    public String getAlarmKey() {
        return alarmKey;
    }

    public String getThumbKey() {
        return thumbKey;
    }

    public Integer getDurationMs() {
        return durationMs;
    }

    public ClipStatus getStatus() {
        return status;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    /** A new original is on its way to sourceKey; anything processed from the previous one no longer applies. */
    public void uploadStarted(String sourceKey) {
        uploadStarted(sourceKey, null);
    }

    /** @param trim the part of the new original to keep, or null for all of it */
    public void uploadStarted(String sourceKey, ClipTrim trim) {
        uploadStarted(sourceKey, trim, null);
    }

    /** @param edits what the video gets when it's processed besides the trim, or null for nothing */
    public void uploadStarted(String sourceKey, ClipTrim trim, VideoEdits edits) {
        this.sourceKey = sourceKey;
        this.edits = edits == null || edits.isEmpty() ? null : edits;
        this.trimStartMs = trim == null ? null : trim.startMs();
        this.trimEndMs = trim == null ? null : trim.endMs();
        this.videoKey = null;
        this.audioKey = null;
        this.alarmKey = null;
        this.thumbKey = null;
        this.durationMs = null;
        this.status = ClipStatus.UPLOADING;
        this.failureReason = null;
    }

    public void markProcessing() {
        this.status = ClipStatus.PROCESSING;
        this.failureReason = null;
    }

    public void markReady(String videoKey, String audioKey, String alarmKey, String thumbKey, Integer durationMs) {
        this.videoKey = videoKey;
        this.audioKey = audioKey;
        this.alarmKey = alarmKey;
        this.thumbKey = thumbKey;
        this.durationMs = durationMs;
        this.status = ClipStatus.READY;
    }

    /** @param reason for the uploader, e.g. that the clip is too long */
    public void markFailed(String reason) {
        this.status = ClipStatus.FAILED;
        this.failureReason = reason;
    }

    public String getPendingSourceKey() {
        return pendingSourceKey;
    }

    /** The part of the replacement to keep, or null for all of it. */
    public ClipTrim getPendingTrim() {
        return pendingTrimStartMs == null ? null : new ClipTrim(pendingTrimStartMs, pendingTrimEndMs);
    }

    /** UPLOADING, PROCESSING or FAILED while a replacement is on its way; null when there's none. */
    public ClipStatus getPendingStatus() {
        return pendingStatus;
    }

    public String getPendingFailureReason() {
        return pendingFailureReason;
    }

    /** A replacement for this live clip is on its way to sourceKey; the clip itself stays as it is until it's ready. */
    public void replacementStarted(String sourceKey, ClipTrim trim) {
        replacementStarted(sourceKey, trim, null);
    }

    public void replacementStarted(String sourceKey, ClipTrim trim, VideoEdits edits) {
        this.pendingSourceKey = sourceKey;
        this.pendingEdits = edits == null || edits.isEmpty() ? null : edits;
        this.pendingTrimStartMs = trim == null ? null : trim.startMs();
        this.pendingTrimEndMs = trim == null ? null : trim.endMs();
        this.pendingStatus = ClipStatus.UPLOADING;
        this.pendingFailureReason = null;
    }

    public void replacementProcessing() {
        this.pendingStatus = ClipStatus.PROCESSING;
        this.pendingFailureReason = null;
    }

    /** The replacement couldn't be used; the live clip is untouched. */
    public void replacementFailed(String reason) {
        this.pendingStatus = ClipStatus.FAILED;
        this.pendingFailureReason = reason;
    }

    /** The replacement is processed: it becomes the clip, in one step. */
    public void replacementReady(String videoKey, String audioKey, String alarmKey, String thumbKey, Integer durationMs) {
        this.sourceKey = pendingSourceKey;
        this.trimStartMs = pendingTrimStartMs;
        this.trimEndMs = pendingTrimEndMs;
        this.edits = pendingEdits;
        markReady(videoKey, audioKey, alarmKey, thumbKey, durationMs);
        this.pendingSourceKey = null;
        this.pendingTrimStartMs = null;
        this.pendingTrimEndMs = null;
        this.pendingStatus = null;
        this.pendingFailureReason = null;
        this.pendingEdits = null;
    }

    /** What the video gets when it's processed besides the trim, or null. */
    public VideoEdits getEdits() {
        return edits;
    }

    public VideoEdits getPendingEdits() {
        return pendingEdits;
    }
}
