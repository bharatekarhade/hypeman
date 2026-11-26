-- The part of the uploaded original a clip keeps, chosen in the admin page. Both null: the whole video. Saved on the
-- clip, so a retry cuts the same part. The 15-second limit lives in the code, not here.
ALTER TABLE clips
    ADD COLUMN trim_start_ms int,
    ADD COLUMN trim_end_ms   int,
    ADD CONSTRAINT clips_trim_check CHECK (
        (trim_start_ms IS NULL AND trim_end_ms IS NULL)
            OR (trim_start_ms >= 0 AND trim_end_ms > trim_start_ms)
        );
