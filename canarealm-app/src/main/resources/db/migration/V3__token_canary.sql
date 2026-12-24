CREATE TABLE canary_run (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    realm_id BIGINT NOT NULL,
    client_id VARCHAR(255) NOT NULL,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at TIMESTAMP WITH TIME ZONE NOT NULL,
    trigger_kind VARCHAR(16) NOT NULL,
    outcome VARCHAR(16) NOT NULL,
    error_kind VARCHAR(32),
    error_message VARCHAR(2000),
    token_lifetime_seconds BIGINT,
    likely_change_id BIGINT,
    CONSTRAINT fk_canary_run_realm FOREIGN KEY (realm_id) REFERENCES realm (id),
    CONSTRAINT fk_canary_run_change FOREIGN KEY (likely_change_id) REFERENCES change (id),
    CONSTRAINT ck_canary_run_outcome CHECK (outcome IN ('passed', 'failed', 'error')),
    CONSTRAINT ck_canary_run_trigger CHECK (trigger_kind IN ('scheduled', 'after-change')),
    CONSTRAINT ck_canary_run_error CHECK ((outcome = 'error') = (error_kind IS NOT NULL))
);

CREATE INDEX ix_canary_run_realm_client ON canary_run (realm_id, client_id, id);

CREATE TABLE canary_failure (
    canary_run_id BIGINT NOT NULL,
    seq INTEGER NOT NULL,
    expectation VARCHAR(32) NOT NULL,
    sentence VARCHAR(1000) NOT NULL,
    CONSTRAINT pk_canary_failure PRIMARY KEY (canary_run_id, seq),
    CONSTRAINT fk_canary_failure_run FOREIGN KEY (canary_run_id) REFERENCES canary_run (id)
);

ALTER TABLE problem ALTER COLUMN opened_change_id DROP NOT NULL;
ALTER TABLE problem ALTER COLUMN opened_snapshot_id DROP NOT NULL;
ALTER TABLE problem ADD COLUMN opened_canary_run_id BIGINT;
ALTER TABLE problem ADD COLUMN resolved_canary_run_id BIGINT;
ALTER TABLE problem ADD CONSTRAINT fk_problem_opened_canary_run FOREIGN KEY (opened_canary_run_id) REFERENCES canary_run (id);
ALTER TABLE problem ADD CONSTRAINT fk_problem_resolved_canary_run FOREIGN KEY (resolved_canary_run_id) REFERENCES canary_run (id);
ALTER TABLE problem ADD CONSTRAINT ck_problem_origin CHECK (opened_change_id IS NOT NULL OR opened_canary_run_id IS NOT NULL);
ALTER TABLE problem DROP CONSTRAINT ck_problem_state;
ALTER TABLE problem ADD CONSTRAINT ck_problem_state CHECK (
    (state = 'open' AND open_marker IS NOT NULL AND open_marker = 1 AND resolved_at IS NULL
        AND resolved_change_id IS NULL AND resolved_canary_run_id IS NULL AND resolution IS NULL)
    OR (state = 'resolved' AND open_marker IS NULL AND resolved_at IS NOT NULL AND resolution IS NOT NULL
        AND (resolved_change_id IS NOT NULL OR resolved_canary_run_id IS NOT NULL OR resolution = 'accepted')));

ALTER TABLE notification ADD COLUMN chat_json TEXT;
