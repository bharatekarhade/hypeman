package com.hypeman.user.model;

import java.util.UUID;

/**
 * Published inside the deleting transaction, just before the user row goes, so other modules can deal with what the
 * user made without this module depending on them: their packs come down.
 */
public record UserDeletingEvent(UUID userId) {
}
