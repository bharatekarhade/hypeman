package com.hypeman.pack.controller;

import com.hypeman.auth.service.TokenService;
import com.hypeman.pack.service.BlockService;
import com.hypeman.pack.service.BlockService.Blocked;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The people a signed-in user blocked: their packs don't show in the store for them. A block is named by one of their packs. */
@RestController
@RequestMapping("/v1/me/blocks")
class BlockController {

    private final BlockService blocks;

    BlockController(BlockService blocks) {
        this.blocks = blocks;
    }

    /** 204: whoever made the pack is blocked. */
    @PostMapping
    ResponseEntity<Void> block(@AuthenticationPrincipal Jwt token, @Valid @RequestBody BlockRequest body) {
        blocks.block(TokenService.userId(token), body.packId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping
    List<Blocked> list(@AuthenticationPrincipal Jwt token) {
        return blocks.blocked(TokenService.userId(token));
    }

    /** 204: whoever made the pack is unblocked. */
    @DeleteMapping("/{packId}")
    ResponseEntity<Void> unblock(@AuthenticationPrincipal Jwt token, @PathVariable UUID packId) {
        blocks.unblock(TokenService.userId(token), packId);
        return ResponseEntity.noContent().build();
    }

    record BlockRequest(@NotNull UUID packId) {
    }
}
