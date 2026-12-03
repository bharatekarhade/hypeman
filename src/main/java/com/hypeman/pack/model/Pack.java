package com.hypeman.pack.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

/** A set of four clips, one per role. A default pack has no creator and is shown to everyone; it's free unless sold. */
@Entity
@Table(name = "packs")
public class Pack {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    private UUID creatorId;

    private String slug;

    private String title;

    private String description;

    private String photoKey;

    private String productId;

    private String priceTier;

    private boolean isFree;

    private boolean isExplicit;

    @Enumerated(EnumType.STRING)
    private PackStatus status = PackStatus.DRAFT;

    private Integer featuredRank;

    /** The account that made the pack; never changes. Null only once it's taken down after the owner left. */
    private UUID ownerUserId;

    /** Shown as "by …": the owner's name as it was when the pack was submitted, reviewed with the pack. */
    private String ownerName;

    /** Goes up with every change a phone that installed the pack should pick up. */
    private int contentVersion = 1;

    private Instant submittedAt;

    /** The content version that was approved. */
    private Integer reviewedVersion;

    private String rejectionReason;

    /** The community terms the owner accepted when submitting. */
    private String termsVersion;

    /** Taken down for cause: phones that have the pack delete it too. Null when the owner removed it themselves. */
    private Instant takenDownAt;

    private String takedownReason;

    @Column(insertable = false, updatable = false)
    private Instant createdAt;

    @Column(insertable = false, updatable = false)
    private Instant updatedAt;

    protected Pack() {
    }

    /** Hypeman's own account, which owns the packs made in the admin page (V12). */
    public static final UUID HYPEMAN = UUID.fromString("00000000-0000-7000-8000-000000000001");

    /** A free pack made in the admin page, owned by Hypeman. */
    public static Pack defaultPack(String slug, String title, String description, boolean explicit) {
        Pack pack = new Pack();
        pack.ownerUserId = HYPEMAN;
        pack.ownerName = "Hypeman";
        pack.slug = slug;
        pack.title = title;
        pack.description = description;
        pack.isFree = true;
        pack.isExplicit = explicit;
        return pack;
    }

    /** A free draft made by a signed-in user. Its "by …" name is saved when it's submitted. */
    public static Pack ownedBy(UUID owner, String slug, String title, String description, boolean explicit) {
        Pack pack = new Pack();
        pack.ownerUserId = owner;
        pack.slug = slug;
        pack.title = title;
        pack.description = description;
        pack.isFree = true;
        pack.isExplicit = explicit;
        return pack;
    }

    /** Sells the pack as this App Store product. */
    public Pack sellAs(String productId) {
        this.productId = productId;
        this.isFree = false;
        return this;
    }

    /** New details. The free/paid choice, App Store product and slug stay as they are: buyers paid for those. */
    public Pack edit(String title, String description, boolean explicit) {
        this.title = title;
        this.description = description;
        this.isExplicit = explicit;
        return contentChanged();
    }

    /** Something phones should download again changed: details, a line or a clip. */
    public Pack contentChanged() {
        this.contentVersion++;
        return this;
    }

    /**
     * Into review, as submitted. The name shown as "by …" is fixed now and reviewed with the pack; the owner renaming
     * their account later doesn't change it.
     */
    public Pack submit(String ownerName, String termsVersion, Instant at) {
        this.ownerName = ownerName;
        this.termsVersion = termsVersion;
        this.submittedAt = at;
        this.rejectionReason = null;
        this.status = PackStatus.IN_REVIEW;
        return this;
    }

    /** Approved as reviewed: into the store. */
    public Pack approve(int reviewedVersion) {
        this.reviewedVersion = reviewedVersion;
        this.status = PackStatus.PUBLISHED;
        return this;
    }

    /** Back to its owner to fix and resubmit. */
    public Pack reject(String reason) {
        this.rejectionReason = reason;
        this.status = PackStatus.REJECTED;
        return this;
    }

    /** Out of the store for breaking the rules. Unlike an owner's removal, phones that have it delete it too. */
    public Pack takeDown(String reason, Instant at) {
        this.takedownReason = reason;
        this.takenDownAt = at;
        this.status = PackStatus.REMOVED;
        return contentChanged();
    }

    public Pack publish(){
        this.status = PackStatus.PUBLISHED;
        return this;
    }

    /** Takes the pack out of the store. People who bought it keep it. */
    public Pack remove() {
        this.status = PackStatus.REMOVED;
        return this;
    }

    public UUID getId() {
        return id;
    }

    public UUID getCreatorId() {
        return creatorId;
    }

    public String getSlug() {
        return slug;
    }

    public String getTitle() {
        return title;
    }

    public String getDescription() {
        return description;
    }

    public String getPhotoKey() {
        return photoKey;
    }

    /** The App Store product that sells this pack; null for a free pack. */
    public String getProductId() {
        return productId;
    }

    public boolean isFree() {
        return isFree;
    }

    public boolean isExplicit() {
        return isExplicit;
    }

    public PackStatus getStatus() {
        return status;
    }

    public Integer getFeaturedRank() {
        return featuredRank;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public int getContentVersion() {
        return contentVersion;
    }

    public UUID getOwnerUserId() {
        return ownerUserId;
    }

    public String getOwnerName() {
        return ownerName;
    }

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    public Integer getReviewedVersion() {
        return reviewedVersion;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public String getTermsVersion() {
        return termsVersion;
    }

    public Instant getTakenDownAt() {
        return takenDownAt;
    }

    public String getTakedownReason() {
        return takedownReason;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
