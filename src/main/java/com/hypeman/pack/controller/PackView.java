package com.hypeman.pack.controller;

import com.hypeman.pack.model.CatalogPack;
import com.hypeman.pack.model.ClipRole;
import com.hypeman.pack.model.Pack;
import java.util.List;
import java.util.UUID;

/**
 * A pack as the app's store shows it. The purchases response uses it too, for pulled packs the user owns.
 *
 * @param productId      the App Store product a paid pack is sold as; null when it's free
 * @param contentVersion goes up whenever the pack's details, lines or clips change; the app downloads it again then
 * @param ownerName      shown as "by …": the maker's name when the pack was submitted, "Hypeman" for Hypeman's own
 * @param featured       one of Hypeman's own packs; false for a community pack
 */
public record PackView(UUID id, String slug, String title, String description, boolean isExplicit, boolean isFree, String productId,
                       int contentVersion, String ownerName, boolean featured, List<ClipView> clips) {

    public static PackView of(CatalogPack entry) {
        List<ClipView> clips = entry.clips().stream().map(clip -> new ClipView(clip.getRole(), clip.getCaption())).toList();
        return new PackView(entry.pack().getId(), entry.pack().getSlug(), entry.pack().getTitle(), entry.pack().getDescription(),
                entry.pack().isExplicit(), entry.pack().isFree(), entry.pack().getProductId(), entry.pack().getContentVersion(),
                entry.pack().getOwnerName(), Pack.HYPEMAN.equals(entry.pack().getOwnerUserId()), clips);
    }

    public record ClipView(ClipRole role, String caption) {
    }
}
