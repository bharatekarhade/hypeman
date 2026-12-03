package com.hypeman.pack.repository;

import com.hypeman.pack.model.Pack;
import com.hypeman.pack.model.PackStatus;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PackRepository extends JpaRepository<Pack, UUID> {

    Optional<Pack> findBySlug(String slug);

    /** The pack sold as this App Store product. */
    Optional<Pack> findByProductId(String productId);

    /** The slug itself and any numbered ones (base-2, base-3, …). Slugs are only a-z, 0-9 and -, so no like wildcards. */
    @Query("select p.slug from Pack p where p.slug = :base or p.slug like concat(:base, '-%')")
    Set<String> findSlugsLike(String base);

    List<Pack> findByStatusOrderByFeaturedRankAsc(PackStatus status);

    /** The review queue: oldest submission first. */
    List<Pack> findByStatusOrderBySubmittedAtAsc(PackStatus status);

    /** Someone's own packs, newest first. */
    List<Pack> findByOwnerUserIdOrderByCreatedAtDesc(UUID ownerUserId);

    /** The people someone blocked (the blocks table from V5): their packs don't show for them. */
    @Query(value = "select blocked_id from blocks where blocker_id = :viewer", nativeQuery = true)
    Set<UUID> blockedBy(UUID viewer);

    /** How many of someone's packs are in these states, for the limits on community packs. */
    long countByOwnerUserIdAndStatusIn(UUID ownerUserId, Collection<PackStatus> statuses);

    List<Pack> findAllByOrderByCreatedAtDesc();
}
