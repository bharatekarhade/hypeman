package com.hypeman.pack.service;

import com.hypeman.common.ApplicationException;
import com.hypeman.common.Ids;
import com.hypeman.pack.model.Pack;
import com.hypeman.pack.model.PackReport;
import com.hypeman.pack.model.PackStatus;
import com.hypeman.pack.model.ReportReason;
import com.hypeman.pack.repository.PackReportRepository;
import com.hypeman.pack.repository.PackRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reports on packs in the store, signed in or not. They reach the review queue; three open reports from different
 * signed-in people hide a community pack until they're handled.
 */
@Service
public class ReportService {

    /** Open reports from different signed-in people that hide a community pack. */
    public static final int HIDE_AFTER = 3;
    static final int MAX_A_DAY_PER_PERSON = 20;
    static final int MAX_SIGNED_OUT_AN_HOUR_PER_PACK = 30;
    static final int MAX_NOTE_LENGTH = 500;

    private final PackRepository packs;
    private final PackReportRepository reports;
    private final Clock clock;

    ReportService(PackRepository packs, PackReportRepository reports, Clock clock) {
        this.packs = packs;
        this.reports = reports;
        this.clock = clock;
    }

    /**
     * Reports a pack in the store. Reporting the same pack again while the first report is open changes nothing.
     *
     * @param reporter the signed-in user, or null when signed out
     */
    @Transactional
    public void report(UUID packId, UUID reporter, ReportReason reason, String note) {
        Pack pack = packs.findById(packId)
                .filter(found -> found.getStatus() == PackStatus.PUBLISHED)
                .orElseThrow(() -> new ApplicationException("PACK_NOT_FOUND", "That pack doesn't exist."));
        if (reason == null) {
            throw new ApplicationException("VALIDATION_FAILED", "Pick a reason for the report.");
        }
        String trimmed = note == null || note.isBlank() ? null : note.trim();
        if (trimmed != null && trimmed.length() > MAX_NOTE_LENGTH) {
            throw new ApplicationException("VALIDATION_FAILED", "Keep the note to " + MAX_NOTE_LENGTH + " characters or fewer.");
        }
        Instant now = clock.instant();
        if (reporter != null) {
            if (reports.existsByPackIdAndReporterUserIdAndStatus(pack.getId(), reporter, PackReport.Status.OPEN)) {
                return;
            }
            if (reports.countByReporterSince(reporter, now.minus(Duration.ofDays(1))) >= MAX_A_DAY_PER_PERSON) {
                throw new ApplicationException("LIMIT_REACHED", "That's a lot of reports for one day. Try again tomorrow.");
            }
        } else if (reports.countSignedOutSince(pack.getId(), now.minus(Duration.ofHours(1))) >= MAX_SIGNED_OUT_AN_HOUR_PER_PACK) {
            throw new ApplicationException("LIMIT_REACHED", "This pack was reported a lot just now. Sign in to report it.");
        }
        reports.save(new PackReport(Ids.uuidV7(clock), pack.getId(), reporter, reason, trimmed));
    }
}
