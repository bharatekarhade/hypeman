package com.hypeman.purchase.controller;

import com.hypeman.auth.service.TokenService;
import com.hypeman.pack.controller.PackView;
import com.hypeman.pack.service.PackService;
import com.hypeman.purchase.model.Entitlements;
import com.hypeman.purchase.service.PurchaseService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The app reports each StoreKit purchase and restore here, and asks what the user owns. */
@RestController
@RequestMapping("/v1/purchases")
class PurchaseController {

    private final PurchaseService purchases;
    private final PackService packs;

    PurchaseController(PurchaseService purchases, PackService packs) {
        this.purchases = purchases;
        this.packs = packs;
    }

    @GetMapping
    PurchasesView entitlements(@AuthenticationPrincipal Jwt token) {
        return view(purchases.entitlements(TokenService.userId(token)));
    }

    /** @return what the user owns now, with this purchase */
    @PostMapping
    PurchasesView record(@AuthenticationPrincipal Jwt token, @Valid @RequestBody PurchaseRequest body) {
        return view(purchases.record(TokenService.userId(token), body.signedTransaction()));
    }

    private PurchasesView view(Entitlements entitlements) {
        return new PurchasesView(entitlements.packIds(), packs.pulled(entitlements.packIds()).stream().map(PackView::of).toList());
    }

    /** @param signedTransaction StoreKit's jwsRepresentation of the transaction */
    record PurchaseRequest(@NotBlank String signedTransaction) {
    }

    /**
     * @param packIds     the packs the user bought, refunds left out
     * @param pulledPacks the ones among them no longer in the store, so the app can still offer them for download
     */
    record PurchasesView(List<UUID> packIds, List<PackView> pulledPacks) {
    }
}
