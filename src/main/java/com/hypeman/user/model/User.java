package com.hypeman.user.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "users")
public class User {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    private String displayName;

    private Instant bannedAt;

    /** Strikes for packs taken down for breaking the rules (V13). */
    private int strikes;

    /** Three strikes: can't make or submit packs; the account itself still works. */
    private Instant submitBannedAt;

    @Column(insertable = false, updatable = false)
    private Instant createdAt;

    /** Kept current by the database's set_updated_at trigger. */
    @Column(insertable = false, updatable = false)
    private Instant updatedAt;

    public UUID getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean isBanned() {
        return bannedAt != null;
    }

    public Instant getBannedAt() {
        return bannedAt;
    }

    public int getStrikes() {
        return strikes;
    }

    /** Can't make, fill or submit packs any more. */
    public boolean isSubmitBanned() {
        return submitBannedAt != null;
    }

    public Instant getSubmitBannedAt() {
        return submitBannedAt;
    }

    /** A strike for a pack taken down for breaking the rules. The third stops them making or submitting packs. */
    public void strike(Instant at) {
        strikes++;
        if (strikes >= 3 && submitBannedAt == null) {
            submitBannedAt = at;
        }
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void rename(String displayName) {
        this.displayName = displayName;
    }

    public void ban(Instant at) {
        bannedAt = at;
    }

    public void unban() {
        bannedAt = null;
    }
}
