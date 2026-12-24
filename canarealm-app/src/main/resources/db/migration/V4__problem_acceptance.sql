ALTER TABLE problem ADD COLUMN accepted_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE problem ADD COLUMN accepted_by VARCHAR(255);
ALTER TABLE problem ADD COLUMN accepted_reason VARCHAR(1000);

UPDATE problem SET accepted_at = resolved_at, accepted_by = 'canarealm.problems.accepted' WHERE resolution = 'accepted';

ALTER TABLE problem ADD CONSTRAINT ck_problem_accepted CHECK (
    (resolution = 'accepted' AND accepted_at IS NOT NULL AND accepted_by IS NOT NULL)
    OR (COALESCE(resolution, '') <> 'accepted' AND accepted_at IS NULL AND accepted_by IS NULL AND accepted_reason IS NULL));

CREATE INDEX ix_problem_opened_change ON problem (opened_change_id);
CREATE INDEX ix_problem_resolved_change ON problem (resolved_change_id);
CREATE INDEX ix_problem_opened_canary_run ON problem (opened_canary_run_id);
CREATE INDEX ix_canary_run_likely_change ON canary_run (likely_change_id);
CREATE INDEX ix_notification_problem ON notification (problem_id, id);
