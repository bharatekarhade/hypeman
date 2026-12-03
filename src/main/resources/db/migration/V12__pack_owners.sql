-- Every pack has an owner: the account that made it, set when it's created and never changed.

-- Hypeman's own account. It owns the packs made in the admin page and has no way to sign in.
INSERT INTO users (id, display_name) VALUES ('00000000-0000-7000-8000-000000000001', 'Hypeman');

ALTER TABLE packs
    -- Cleared only once the pack is taken down (the owner deleted their account).
    ADD COLUMN owner_user_id    uuid REFERENCES users (id) ON DELETE SET NULL,
    -- The name shown as "by …": the owner's display name, saved when the pack is submitted and reviewed with it, so a
    -- later rename can't change a live pack.
    ADD COLUMN owner_name       text,
    ADD COLUMN submitted_at     timestamptz,
    -- The content_version that was approved: what was reviewed is what goes live.
    ADD COLUMN reviewed_version int,
    ADD COLUMN rejection_reason text,
    -- The community terms the owner accepted on submit.
    ADD COLUMN terms_version    text,
    -- Taken down for cause (status REMOVED): phones that have it delete it too. An owner's own removal leaves this null.
    ADD COLUMN taken_down_at    timestamptz,
    ADD COLUMN takedown_reason  text;

UPDATE packs SET owner_user_id = '00000000-0000-7000-8000-000000000001', owner_name = 'Hypeman';

ALTER TABLE packs ADD CONSTRAINT packs_owner_check CHECK (owner_user_id IS NOT NULL OR taken_down_at IS NOT NULL);
CREATE INDEX packs_owner_status_idx ON packs (owner_user_id, status);
CREATE INDEX packs_review_idx ON packs (submitted_at) WHERE status = 'IN_REVIEW';
