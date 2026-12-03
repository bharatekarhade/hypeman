-- Keeping community packs in check: reports on packs, and strikes. Blocking someone uses the blocks table from V5.

-- A report on a pack. reporter_user_id is null when the reporter was signed out: such reports reach the review queue
-- but don't count toward hiding a pack, so nobody can hide one with throwaway reports.
CREATE TABLE pack_reports
(
    id               uuid PRIMARY KEY,
    pack_id          uuid        NOT NULL REFERENCES packs (id) ON DELETE CASCADE,
    reporter_user_id uuid REFERENCES users (id) ON DELETE SET NULL,
    reason           text        NOT NULL
        CHECK (reason IN ('COPYRIGHT', 'OFFENSIVE', 'IMPERSONATION', 'CHILD_SAFETY', 'SPAM', 'OTHER')),
    note             text,
    status           text        NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'ACTIONED', 'DISMISSED')),
    created_at       timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX pack_reports_status_idx ON pack_reports (status, created_at);
CREATE INDEX pack_reports_pack_idx ON pack_reports (pack_id);
-- One open report per signed-in person per pack.
CREATE UNIQUE INDEX pack_reports_once_per_reporter ON pack_reports (pack_id, reporter_user_id)
    WHERE reporter_user_id IS NOT NULL AND status = 'OPEN';

ALTER TABLE users
    -- Strikes for packs taken down for breaking the rules.
    ADD COLUMN strikes          int NOT NULL DEFAULT 0 CHECK (strikes >= 0),
    -- Three strikes: can't create or submit packs any more. The account itself still works (banned_at is the full ban).
    ADD COLUMN submit_banned_at timestamptz;
