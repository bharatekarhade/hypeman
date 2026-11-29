package com.hypeman.pack.model;

import java.net.URI;

/**
 * One clip as the store previews it, before the pack is used or bought: short-lived signed links.
 *
 * @param thumbUrl a still from the clip
 * @param videoUrl the clip itself, or null when it's kept for buyers: a paid pack previews only its START clip
 */
public record ClipPreview(ClipRole role, String caption, URI thumbUrl, URI videoUrl) {
}
