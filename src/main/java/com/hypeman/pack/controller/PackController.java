package com.hypeman.pack.controller;

import com.hypeman.auth.service.TokenService;
import com.hypeman.pack.model.ClipMedia;
import com.hypeman.pack.model.ClipPreview;
import com.hypeman.pack.service.PackService;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The store's catalog. Public: the app shows packs before anyone signs in. */
@RestController
@RequestMapping("/v1/packs")
class PackController {

    private final PackService packs;

    PackController(PackService packs) {
        this.packs = packs;
    }

    @GetMapping
    List<PackView> catalog() {
        return packs.catalog().stream().map(PackView::of).toList();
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
