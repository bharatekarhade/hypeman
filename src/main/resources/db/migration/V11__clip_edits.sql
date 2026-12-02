-- What a clip's video gets when it's processed, beyond the trim: crop, rotation, mirroring, the still and a volume
-- boost. JSON, so new editing tools need no migration; null means none. pending_edits goes with a live clip's
-- replacement video (V10) and becomes edits when that replacement swaps in.
ALTER TABLE clips
    ADD COLUMN edits         jsonb,
    ADD COLUMN pending_edits jsonb;
