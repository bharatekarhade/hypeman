package com.hypeman.pack.repository;

import com.hypeman.pack.model.PackReport;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface PackReportRepository extends JpaRepository<PackReport, UUID> {

    boolean existsByPackIdAndReporterUserIdAndStatus(UUID packId, UUID reporterUserId, PackReport.Status status);

    List<PackReport> findByStatusOrderByCreatedAtAsc(PackReport.Status status);

    /** Closes a pack's open reports, as acted on or dismissed. */
    @Modifying
    @Query("update PackReport r set r.status = :to where r.packId = :packId and r.status = com.hypeman.pack.model.PackReport.Status.OPEN")
    int closeOpen(UUID packId, PackReport.Status to);

    /** Reports someone made since then, for their daily limit. */
    @Query(value = "select count(*) from pack_reports where reporter_user_id = :reporter and created_at > :since", nativeQuery = true)
    long countByReporterSince(UUID reporter, Instant since);

    /** Signed-out reports on a pack since then, for the per-pack limit on those. */
    @Query(value = "select count(*) from pack_reports where pack_id = :packId and reporter_user_id is null and created_at > :since",
            nativeQuery = true)
    long countSignedOutSince(UUID packId, Instant since);

    /** Packs with this many open reports from different signed-in people: hidden from the store until they're handled. */
    @Query(value = """
            select pack_id from pack_reports
            where status = 'OPEN' and reporter_user_id is not null
            group by pack_id having count(distinct reporter_user_id) >= :reports""", nativeQuery = true)
    Set<UUID> reportedByAtLeast(int reports);
}
