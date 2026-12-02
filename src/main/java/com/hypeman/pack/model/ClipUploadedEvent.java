package com.hypeman.pack.model;

import com.hypeman.media.model.VideoEdits;
import java.util.UUID;

/**
 * A clip's original reached S3 and is waiting to be processed. Published inside the transaction that marked it PROCESSING.
 *
 * @param trim  the part of the original to keep, or null for all of it
 * @param edits crop, rotation and the rest, or null for none
 */
public record ClipUploadedEvent(UUID clipId, String sourceKey, ClipTrim trim, VideoEdits edits) {
}
