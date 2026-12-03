package com.hypeman.pack.controller;

import com.hypeman.admin.service.AuditLog;
import com.hypeman.pack.controller.AdminPackController.AdminPackView;
import com.hypeman.pack.model.Pack;
import com.hypeman.pack.model.PackReport;
import com.hypeman.pack.model.PackStatus;
import com.hypeman.pack.model.ReportReason;
import com.hypeman.pack.service.PackService;
import com.hypeman.pack.service.PackService.ReportedPack;
import com.hypeman.user.model.User;
import com.hypeman.user.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reviewing community packs and handling reports: the queue, approve, reject, take down, dismiss reports, strikes.
 * Behind the admin token, and every action goes in the audit log.
 */
@RestController
@RequestMapping("/v1/admin")
class AdminReviewController {

    private final PackService packs;
    private final UserService users;
    private final AuditLog audit;

    AdminReviewController(PackService packs, UserService users, AuditLog audit) {
        this.packs = packs;
        this.users = users;
        this.audit = audit;
    }

    /** Submitted packs, oldest first, with their clips to watch. */
    @GetMapping("/review")
    List<AdminPackView> queue() {
        return packs.reviewQueue().stream().map(entry -> AdminPackView.of(entry, packs::links)).toList();
    }

    /** Into the store, as reviewed: {@code contentVersion} is the one watched; a pack that changed since is a 409. */
    @PostMapping("/packs/{packId}/approve")
    AdminPackView approve(@PathVariable UUID packId, @Valid @RequestBody ApproveRequest body) {
        packs.approve(packId, body.contentVersion());
        audit.record("pack.approve", "pack:" + packId, "version " + body.contentVersion());
        return AdminPackView.of(packs.pack(packId), packs::links);
    }

    /** Back to its owner, who sees the reason. */
    @PostMapping("/packs/{packId}/reject")
    AdminPackView reject(@PathVariable UUID packId, @Valid @RequestBody ReasonRequest body) {
        packs.reject(packId, body.reason());
        audit.record("pack.reject", "pack:" + packId, body.reason().strip());
        return AdminPackView.of(packs.pack(packId), packs::links);
    }

    /**
     * Out of the store for breaking the rules, and off phones that have it. With {@code strike}, its owner gets a
     * strike; the third stops them making or submitting packs.
     */
    @PostMapping("/packs/{packId}/takedown")
    AdminPackView takeDown(@PathVariable UUID packId, @Valid @RequestBody TakedownRequest body) {
        Pack pack = packs.takeDown(packId, body.reason());
        audit.record("pack.takedown", "pack:" + packId, body.reason().strip());
        if (body.strike() && pack.getOwnerUserId() != null && !Pack.HYPEMAN.equals(pack.getOwnerUserId())) {
            users.strike(pack.getOwnerUserId());
            audit.record("user.strike", "user:" + pack.getOwnerUserId(), "pack:" + packId);
        }
        return AdminPackView.of(packs.pack(packId), packs::links);
    }

    /** Open reports, grouped by pack, oldest first; {@code hidden} packs are out of the store until handled. */
    @GetMapping("/reports")
    List<ReportedPackView> reports() {
        return packs.openReports().stream().map(ReportedPackView::of).toList();
    }

    /** Closes a pack's open reports as dismissed; a pack they hid comes back to the store. */
    @PostMapping("/packs/{packId}/reports/dismiss")
    DismissedView dismiss(@PathVariable UUID packId) {
        int dismissed = packs.dismissReports(packId);
        audit.record("reports.dismiss", "pack:" + packId, dismissed + " reports");
        return new DismissedView(dismissed);
    }

    /** A strike by hand, for anything outside a takedown. The third stops them making or submitting packs. */
    @PostMapping("/users/{userId}/strike")
    StrikeView strike(@PathVariable UUID userId, @Valid @RequestBody ReasonRequest body) {
        User user = users.strike(userId);
        audit.record("user.strike", "user:" + userId, body.reason().strip());
        return StrikeView.of(user);
    }

    record ApproveRequest(@NotNull Integer contentVersion) {
    }

    record ReasonRequest(@NotBlank @Size(max = 500) String reason) {
    }

    record TakedownRequest(@NotBlank @Size(max = 500) String reason, boolean strike) {
    }

    record DismissedView(int dismissed) {
    }

    record StrikeView(UUID userId, String displayName, int strikes, Instant submitBannedAt) {

        static StrikeView of(User user) {
            return new StrikeView(user.getId(), user.getDisplayName(), user.getStrikes(), user.getSubmitBannedAt());
        }
    }

    /** @param hidden left out of the store until the reports are handled */
    record ReportedPackView(UUID packId, String title, String ownerName, UUID ownerUserId, PackStatus status, boolean hidden,
                            List<ReportView> reports) {

        static ReportedPackView of(ReportedPack entry) {
            Pack pack = entry.pack();
            return new ReportedPackView(pack.getId(), pack.getTitle(), pack.getOwnerName(), pack.getOwnerUserId(), pack.getStatus(),
                    entry.hidden(), entry.reports().stream().map(ReportView::of).toList());
        }
    }

    /** @param signedIn whether it counts toward hiding the pack */
    record ReportView(UUID id, ReportReason reason, String note, boolean signedIn, Instant createdAt) {

        static ReportView of(PackReport report) {
            return new ReportView(report.getId(), report.getReason(), report.getNote(), report.getReporterUserId() != null,
                    report.getCreatedAt());
        }
    }
}
