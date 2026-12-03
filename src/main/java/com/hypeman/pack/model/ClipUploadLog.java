package com.hypeman.pack.model;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** One clip upload a user asked for, with its size: what the daily upload limit and the storage cap count. */
@Entity
@Table(name = "clip_uploads")
public class ClipUploadLog {

    @Id
    private UUID id;

    private UUID userId;

    private UUID packId;

    private long sizeBytes;

    private Instant createdAt;

    protected ClipUploadLog() {
    }

    public ClipUploadLog(UUID id, UUID userId, UUID packId, long sizeBytes, Instant createdAt) {
        this.id = id;
        this.userId = userId;
        this.packId = packId;
        this.sizeBytes = sizeBytes;
        this.createdAt = createdAt;
    }
}
