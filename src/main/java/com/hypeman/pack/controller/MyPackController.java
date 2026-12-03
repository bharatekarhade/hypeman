package com.hypeman.pack.controller;

import com.hypeman.auth.service.TokenService;
import com.hypeman.common.ApplicationException;
import com.hypeman.pack.controller.MyPackView.MyClipView;
import com.hypeman.pack.model.Clip;
import com.hypeman.pack.model.ClipUpload;
import com.hypeman.pack.model.Pack;
import com.hypeman.pack.service.PackService;
import com.hypeman.pack.service.PackService.ClipLinks;
import com.hypeman.user.service.UserService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A signed-in user's own packs (community packs): make a draft, fill its four clips, submit it for review, remove it.
 * Every call acts as the user, so anyone else's pack doesn't exist here. Free packs only.
 */
@RestController
@RequestMapping("/v1/me")
class MyPackController {

    private final PackService packs;
    private final UserService users;

    MyPackController(PackService packs, UserService users) {
        this.packs = packs;
        this.users = users;
    }

    @PostMapping("/packs")
    ResponseEntity<MyPackView> create(@AuthenticationPrincipal Jwt token, @Valid @RequestBody CreateRequest body) {
        Pack pack = packs.createPack(maker(token), body.title(), body.description(), body.isExplicit());
        return ResponseEntity.created(URI.create("/v1/me/packs/" + pack.getId())).body(view(pack.getId(), token));
    }

    /** All of my packs, newest first. The list signs no links; one pack's view does. */
    @GetMapping("/packs")
    List<MyPackView> list(@AuthenticationPrincipal Jwt token) {
        return packs.ownedBy(me(token)).stream().map(entry -> MyPackView.of(entry, clip -> new ClipLinks(null, null))).toList();
    }

    @GetMapping("/packs/{packId}")
    MyPackView one(@AuthenticationPrincipal Jwt token, @PathVariable UUID packId) {
        return view(packId, token);
    }

    /** New details: only while it's a draft or after a rejection. */
    @PatchMapping("/packs/{packId}")
    MyPackView edit(@AuthenticationPrincipal Jwt token, @PathVariable UUID packId, @Valid @RequestBody EditPackRequest body) {
        packs.editPack(packId, me(token), body.title(), body.description(), body.isExplicit());
        return view(packId, token);
    }

    @PatchMapping("/clips/{clipId}")
    MyClipView editLine(@AuthenticationPrincipal Jwt token, @PathVariable UUID clipId, @Valid @RequestBody EditClipRequest body) {
        Clip clip = packs.editCaption(clipId, me(token), body.caption());
        return MyClipView.of(clip, packs.links(clip));
    }

    /** Step one of a clip: a signed link to PUT the video to. */
    @PostMapping("/packs/{packId}/clips")
    ClipUpload upload(@AuthenticationPrincipal Jwt token, @PathVariable UUID packId, @Valid @RequestBody ClipUploadRequest body) {
        return packs.requestClipUpload(packId, maker(token), body.role(), body.caption(), body.contentType(), body.sizeBytes(),
                body.trim(), body.edits());
    }

    /** Step two, once the PUT to S3 has finished. */
    @PostMapping("/clips/{clipId}/complete")
    MyClipView complete(@AuthenticationPrincipal Jwt token, @PathVariable UUID clipId) {
        Clip clip = packs.completeClipUpload(clipId, me(token));
        return MyClipView.of(clip, packs.links(clip));
    }

    /** Into review: four ready clips, a name to show, and the community terms accepted. */
    @PostMapping("/packs/{packId}/submit")
    MyPackView submit(@AuthenticationPrincipal Jwt token, @PathVariable UUID packId, @RequestBody(required = false) SubmitRequest body) {
        UUID me = maker(token);
        packs.submit(packId, me, users.get(me).getDisplayName(), body != null && Boolean.TRUE.equals(body.termsAccepted()));
        return view(packId, token);
    }

    /** 204: a draft, rejected or in-review pack is deleted; a live one leaves the store. */
    @DeleteMapping("/packs/{packId}")
    ResponseEntity<Void> remove(@AuthenticationPrincipal Jwt token, @PathVariable UUID packId) {
        packs.removeOwnPack(packId, me(token));
        return ResponseEntity.noContent().build();
    }

    private MyPackView view(UUID packId, Jwt token) {
        return MyPackView.of(packs.ownPackWithClips(packId, me(token)), packs::links);
    }

    private static UUID me(Jwt token) {
        return TokenService.userId(token);
    }

    /** The user, if they may still make packs: three strikes stop new packs, uploads and submissions. */
    private UUID maker(Jwt token) {
        UUID me = me(token);
        if (users.get(me).isSubmitBanned()) {
            throw new ApplicationException("SUBMIT_BANNED",
                    "You can't make or submit packs any more: three of your packs broke the community rules.");
        }
        return me;
    }

    record CreateRequest(@NotNull String title, @NotNull @Size(max = 500) String description, boolean isExplicit) {
    }

    /** @param termsAccepted the user ticked "these clips are me or I have permission" and the community terms */
    record SubmitRequest(Boolean termsAccepted) {
    }
}
