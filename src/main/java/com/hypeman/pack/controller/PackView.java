package com.hypeman.pack.controller;

import com.hypeman.pack.model.CatalogPack;
import com.hypeman.pack.model.ClipRole;
import java.util.List;
import java.util.UUID;

/**
 * A pack as the app's store shows it. The purchases response uses it too, for pulled packs the user owns.
 *
 * @param productId the App Store product a paid pack is sold as; null when it's free
 */
public record PackView(UUID id, String slug, String title, String description, boolean isExplicit, boolean isFree, String productId,
                       List<ClipView> clips) {

    public static PackView of(CatalogPack entry) {
        List<ClipView> clips = entry.clips().stream().map(clip -> new ClipView(clip.getRole(), clip.getCaption())).toList();
        return new PackView(entry.pack().getId(), entry.pack().getSlug(), entry.pack().getTitle(), entry.pack().getDescription(),
                entry.pack().isExplicit(), entry.pack().isFree(), entry.pack().getProductId(), clips);
    }

    public record ClipView(ClipRole role, String caption) {
    }
}
