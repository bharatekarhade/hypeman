package com.hypeman.pack.controller;

import com.hypeman.auth.service.TokenService;
import com.hypeman.common.ApplicationException;
import com.hypeman.pack.model.ClipMedia;
import com.hypeman.pack.model.ClipPreview;
import com.hypeman.pack.model.ReportReason;
import com.hypeman.pack.service.PackService;
import com.hypeman.pack.service.PackService.Section;
import com.hypeman.pack.service.ReportService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The store's catalog. Public: the app shows packs before anyone signs in. */
@RestController
@RequestMapping("/v1/packs")
class PackController {

    private final PackService packs;
    private final ReportService reports;

    PackController(PackService packs, ReportService reports) {
        this.packs = packs;
        this.reports = reports;
    }

    /**
     * The store. {@code section=featured} for Hypeman's packs, {@code community} for everyone else's, neither for both.
     * Signed in, packs from people the user blocked are left out.
     */
    @GetMapping
    List<PackView> catalog(@RequestParam(required = false) String section, @AuthenticationPrincipal Jwt token) {
        UUID viewer = token == null ? null : TokenService.userId(token);
        return packs.catalog(section(section), viewer).stream().map(PackView::of).toList();
    }

    private static Section section(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Section.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApplicationException("VALIDATION_FAILED", "The section is featured or community.");
        }
    }

    /**
     * 202: reported. Works signed out; signed in, it's that person's report, and reporting the same pack again while
     * the first is open changes nothing.
     */
    @PostMapping("/{packId}/report")
    ResponseEntity<Void> report(@PathVariable UUID packId, @AuthenticationPrincipal Jwt token, @RequestBody ReportRequest body) {
        reports.report(packId, token == null ? null : TokenService.userId(token), body.reason(), body.note());
        return ResponseEntity.accepted().build();
    }

    record ReportRequest(ReportReason reason, String note) {
    }

    /**
     * Which of the packs on a phone were taken down for breaking the rules, so the app deletes them. Public: free packs
     * install signed out. Up to 200 ids at a time.
     */
    @PostMapping("/taken-down")
    TakenDownResponse takenDown(@Valid @RequestBody TakenDownRequest body) {
        return new TakenDownResponse(packs.takenDown(body.packIds()));
    }

    record TakenDownRequest(@NotNull @Size(max = 200) List<UUID> packIds) {
    }

    record TakenDownResponse(List<UUID> takenDown) {
    }

    /** A pack in the store, before it's used or bought. Public, and not counted as a download. */
    @GetMapping("/{packId}/preview")
    PreviewResponse preview(@PathVariable UUID packId) {
        return new PreviewResponse(packs.preview(packId));
    }

    /**
     * POST, not GET: each call signs fresh links. A free pack needs no sign-in. A paid one needs sign-in, so each paid
     * download belongs to a user, and that user's purchase, recorded or proven with its signed StoreKit transaction.
     */
    @PostMapping("/{packId}/media")
    MediaResponse media(@PathVariable UUID packId, @AuthenticationPrincipal Jwt token,
                        @RequestBody(required = false) MediaRequest body) {
        UUID userId = token == null ? null : TokenService.userId(token);
        return new MediaResponse(packs.media(packId, userId, body == null ? null : body.signedTransaction(),
                body == null || !Boolean.TRUE.equals(body.update())));
    }

    /**
     * @param signedTransaction StoreKit's jwsRepresentation of the pack's purchase, if the server may not have it yet
     * @param update            true when the app is refreshing a pack it already has after the pack changed: not counted
     *                          as a download. Optional
     */
    record MediaRequest(String signedTransaction, Boolean update) {
    }

    record MediaResponse(List<ClipMedia> clips) {
    }

    record PreviewResponse(List<ClipPreview> clips) {
    }
}
