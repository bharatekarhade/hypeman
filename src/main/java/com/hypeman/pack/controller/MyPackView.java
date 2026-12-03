package com.hypeman.pack.controller;

import com.hypeman.pack.model.CatalogPack;
import com.hypeman.pack.model.Clip;
import com.hypeman.pack.model.ClipRole;
import com.hypeman.pack.model.ClipStatus;
import com.hypeman.pack.model.Pack;
import com.hypeman.pack.model.PackStatus;
import com.hypeman.pack.service.PackService.ClipLinks;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * One of the user's own packs, as their "My packs" screen shows it.
 *
 * @param ownerName       the "by …" name, saved when it was submitted; null before
 * @param rejectionReason why it came back from review, to fix and resubmit
 * @param takenDown       taken out of the store for breaking the rules, with takedownReason
 */
record MyPackView(UUID id, String title, String description, boolean isExplicit, PackStatus status, String ownerName,
                  Instant submittedAt, String rejectionReason, boolean takenDown, String takedownReason, List<MyClipView> clips) {

    static MyPackView of(CatalogPack entry, Function<Clip, ClipLinks> links) {
        Pack pack = entry.pack();
        return new MyPackView(pack.getId(), pack.getTitle(), pack.getDescription(), pack.isExplicit(), pack.getStatus(),
                pack.getOwnerName(), pack.getSubmittedAt(), pack.getRejectionReason(), pack.getTakenDownAt() != null,
                pack.getTakedownReason(), entry.clips().stream().map(clip -> MyClipView.of(clip, links.apply(clip))).toList());
    }

    /** @param thumbUrl with videoUrl, short-lived links to watch the processed clip; null until it's READY */
    record MyClipView(UUID id, ClipRole role, String caption, ClipStatus status, String failureReason, URI thumbUrl, URI videoUrl,
                      Integer durationMs) {

        static MyClipView of(Clip clip, ClipLinks links) {
            return new MyClipView(clip.getId(), clip.getRole(), clip.getCaption(), clip.getStatus(), clip.getFailureReason(),
                    links.thumbUrl(), links.videoUrl(), clip.getDurationMs());
        }
    }
}
