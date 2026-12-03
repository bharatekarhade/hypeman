package com.hypeman.pack.service;

import com.hypeman.common.ApplicationException;
import com.hypeman.pack.model.Pack;
import com.hypeman.pack.repository.PackRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Blocking the person behind a pack, so none of their packs show for you (the blocks table from V5). It's by their
 * account, so a new name doesn't get around it, but their account id is never shown: a block is named by one of their
 * packs.
 */
@Service
public class BlockService {

    private final PackRepository packs;
    private final JdbcTemplate jdbc;

    BlockService(PackRepository packs, JdbcTemplate jdbc) {
        this.packs = packs;
        this.jdbc = jdbc;
    }

    /** Blocks whoever made the pack. Blocking them again changes nothing. */
    @Transactional
    public void block(UUID blocker, UUID packId) {
        UUID owner = ownerOf(packId);
        if (Pack.HYPEMAN.equals(owner)) {
            throw new ApplicationException("VALIDATION_FAILED", "Hypeman's own packs can't be blocked.");
        }
        if (owner.equals(blocker)) {
            throw new ApplicationException("VALIDATION_FAILED", "That's your own pack.");
        }
        jdbc.update("INSERT INTO blocks (blocker_id, blocked_id) VALUES (?, ?) ON CONFLICT DO NOTHING", blocker, owner);
    }

    /** Unblocks whoever made the pack. Unblocking someone who isn't blocked changes nothing. */
    @Transactional
    public void unblock(UUID blocker, UUID packId) {
        jdbc.update("DELETE FROM blocks WHERE blocker_id = ? AND blocked_id = ?", blocker, ownerOf(packId));
    }

    /** The people someone blocked, newest first, each named and identified by their latest pack. */
    @Transactional(readOnly = true)
    public List<Blocked> blocked(UUID blocker) {
        return jdbc.query("""
                        SELECT * FROM (
                            SELECT DISTINCT ON (b.blocked_id) p.id AS pack_id, coalesce(p.owner_name, u.display_name) AS name,
                                   b.created_at
                            FROM blocks b
                            JOIN users u ON u.id = b.blocked_id
                            JOIN packs p ON p.owner_user_id = b.blocked_id
                            WHERE b.blocker_id = ?
                            ORDER BY b.blocked_id, p.created_at DESC
                        ) latest
                        ORDER BY created_at DESC""",
                (row, index) -> new Blocked(row.getObject("pack_id", UUID.class), row.getString("name"),
                        row.getTimestamp("created_at").toInstant()),
                blocker);
    }

    private UUID ownerOf(UUID packId) {
        return packs.findById(packId)
                .map(Pack::getOwnerUserId)
                .orElseThrow(() -> new ApplicationException("PACK_NOT_FOUND", "That pack doesn't exist."));
    }

    /** @param packId one of their packs, to unblock them by */
    public record Blocked(UUID packId, String name, Instant blockedAt) {
    }
}
