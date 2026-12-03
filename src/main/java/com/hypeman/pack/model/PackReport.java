package com.hypeman.pack.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Someone reported a pack. The reporter is null when they were signed out: such a report reaches the review queue but
 * doesn't count toward hiding the pack.
 */
@Entity
@Table(name = "pack_reports")
public class PackReport {

    public enum Status {
        OPEN, ACTIONED, DISMISSED
    }

    @Id
    private UUID id;

    private UUID packId;

    private UUID reporterUserId;

    @Enumerated(EnumType.STRING)
    private ReportReason reason;

    private String note;

    @Enumerated(EnumType.STRING)
    private Status status = Status.OPEN;

    @Column(insertable = false, updatable = false)
    private Instant createdAt;

    protected PackReport() {
    }

    public PackReport(UUID id, UUID packId, UUID reporterUserId, ReportReason reason, String note) {
        this.id = id;
        this.packId = packId;
        this.reporterUserId = reporterUserId;
        this.reason = reason;
        this.note = note;
    }

    public UUID getId() {
        return id;
    }

    public UUID getPackId() {
        return packId;
    }

    public UUID getReporterUserId() {
        return reporterUserId;
    }

    public ReportReason getReason() {
        return reason;
    }

    public String getNote() {
        return note;
    }

    public Status getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
