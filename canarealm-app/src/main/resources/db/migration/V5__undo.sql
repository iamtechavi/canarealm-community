CREATE TABLE undo_run (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    realm_id BIGINT NOT NULL,
    change_id BIGINT NOT NULL,
    problem_id BIGINT,
    requested_by VARCHAR(255) NOT NULL,
    writer_realm VARCHAR(255) NOT NULL,
    writer_client_id VARCHAR(255) NOT NULL,
    plan_digest VARCHAR(64) NOT NULL,
    plan_json TEXT NOT NULL,
    step_count INTEGER NOT NULL,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at TIMESTAMP WITH TIME ZONE,
    outcome VARCHAR(16) NOT NULL,
    running_marker SMALLINT,
    result_check_run_id BIGINT,
    result_snapshot_id BIGINT,
    result_change_id BIGINT,
    result_hash VARCHAR(64),
    check_message VARCHAR(2000),
    error_message VARCHAR(2000),
    CONSTRAINT fk_undo_run_realm FOREIGN KEY (realm_id) REFERENCES realm (id),
    CONSTRAINT fk_undo_run_change FOREIGN KEY (change_id) REFERENCES change (id),
    CONSTRAINT fk_undo_run_problem FOREIGN KEY (problem_id) REFERENCES problem (id),
    CONSTRAINT fk_undo_run_result_snapshot FOREIGN KEY (result_snapshot_id) REFERENCES snapshot (id),
    CONSTRAINT fk_undo_run_result_change FOREIGN KEY (result_change_id) REFERENCES change (id),
    CONSTRAINT uq_undo_run_running UNIQUE (realm_id, running_marker),
    CONSTRAINT ck_undo_run_outcome CHECK (outcome IN ('running', 'done', 'stopped', 'interrupted')),
    CONSTRAINT ck_undo_run_marker CHECK (
        (outcome = 'running' AND running_marker IS NOT NULL AND running_marker = 1 AND finished_at IS NULL)
        OR (outcome <> 'running' AND running_marker IS NULL AND finished_at IS NOT NULL))
);

CREATE INDEX ix_undo_run_realm ON undo_run (realm_id, id);
CREATE INDEX ix_undo_run_change ON undo_run (change_id, id);
CREATE INDEX ix_undo_run_problem ON undo_run (problem_id);
CREATE INDEX ix_undo_run_result_change ON undo_run (result_change_id);

CREATE TABLE undo_step (
    undo_run_id BIGINT NOT NULL,
    seq INTEGER NOT NULL,
    kind VARCHAR(32) NOT NULL,
    sentence VARCHAR(1000) NOT NULL,
    item_seqs VARCHAR(255) NOT NULL,
    status VARCHAR(16) NOT NULL,
    http_status INTEGER,
    detail VARCHAR(1000),
    finished_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT pk_undo_step PRIMARY KEY (undo_run_id, seq),
    CONSTRAINT fk_undo_step_run FOREIGN KEY (undo_run_id) REFERENCES undo_run (id),
    CONSTRAINT ck_undo_step_status CHECK (status IN ('planned', 'done', 'already', 'failed', 'unknown', 'not-run',
        'different', 'unchecked'))
);
