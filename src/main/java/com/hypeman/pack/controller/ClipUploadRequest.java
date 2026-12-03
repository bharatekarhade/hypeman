package com.hypeman.pack.controller;

import com.hypeman.common.ApplicationException;
import com.hypeman.media.model.VideoEdits;
import com.hypeman.pack.model.ClipRole;
import com.hypeman.pack.model.ClipTrim;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * Step one of a clip, from the admin page or a pack's owner. The service checks the caption, content type, trim and
 * edits, so its error messages are the same for both.
 *
 * @param trimStartMs with trimEndMs, the part of the video to keep; leave both out for all of it
 * @param edits       crop, rotation, mirroring, the still and a volume boost; leave out for none
 */
record ClipUploadRequest(@NotNull ClipRole role, String caption, String contentType, @Positive long sizeBytes,
                         Integer trimStartMs, Integer trimEndMs, VideoEdits edits) {

    ClipTrim trim() {
        if (trimStartMs == null && trimEndMs == null) {
            return null;
        }
        if (trimStartMs == null || trimEndMs == null) {
            throw new ApplicationException("VALIDATION_FAILED", "Give both trimStartMs and trimEndMs, or neither.");
        }
        return new ClipTrim(trimStartMs, trimEndMs);
    }
}
