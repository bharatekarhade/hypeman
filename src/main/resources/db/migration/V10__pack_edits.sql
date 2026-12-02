-- Editing a pack after it's published.

-- Bumped on every change a phone should pick up; the app downloads a pack again when its version has moved on.
ALTER TABLE packs ADD COLUMN content_version int NOT NULL DEFAULT 1;

-- A replacement video for a clip of a live pack, processed out of sight while the current one stays live. It replaces
-- the clip's video in one step once it's READY; a failure leaves the live clip as it was.
ALTER TABLE clips
    ADD COLUMN pending_source_key     text,
    ADD COLUMN pending_trim_start_ms  int,
    ADD COLUMN pending_trim_end_ms    int,
    ADD COLUMN pending_status         text CHECK (pending_status IN ('UPLOADING', 'PROCESSING', 'FAILED')),
    ADD COLUMN pending_failure_reason text,
    ADD CONSTRAINT clips_pending_trim_check CHECK (
        (pending_trim_start_ms IS NULL AND pending_trim_end_ms IS NULL)
            OR (pending_trim_start_ms >= 0 AND pending_trim_end_ms > pending_trim_start_ms));
