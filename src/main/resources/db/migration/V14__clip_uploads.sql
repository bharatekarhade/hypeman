-- Every clip upload a user asks for, with its size: what the daily upload limit and the storage cap count.
-- Hypeman's own uploads (the admin page) aren't limited and aren't logged here.
CREATE TABLE clip_uploads
(
    id         uuid PRIMARY KEY,
    user_id    uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    pack_id    uuid        REFERENCES packs (id) ON DELETE SET NULL,
    size_bytes bigint      NOT NULL CHECK (size_bytes > 0),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX clip_uploads_user_created_idx ON clip_uploads (user_id, created_at);
