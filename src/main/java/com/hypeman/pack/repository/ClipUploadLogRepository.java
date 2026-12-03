package com.hypeman.pack.repository;

import com.hypeman.pack.model.ClipUploadLog;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ClipUploadLogRepository extends JpaRepository<ClipUploadLog, UUID> {

    long countByUserIdAndCreatedAtAfter(UUID userId, Instant since);

    /** Bytes someone has uploaded since then. */
    @Query("select coalesce(sum(u.sizeBytes), 0) from ClipUploadLog u where u.userId = :userId and u.createdAt > :since")
    long bytesSince(UUID userId, Instant since);
}
