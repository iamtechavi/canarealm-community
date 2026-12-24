ALTER TABLE change ADD COLUMN analyzed_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE change ADD COLUMN admin_events VARCHAR(16);
ALTER TABLE change ADD COLUMN analysis_note VARCHAR(2000);
ALTER TABLE change ADD COLUMN analysis_error VARCHAR(2000);
ALTER TABLE change ADD COLUMN analysis_attempts INTEGER DEFAULT 0 NOT NULL;

UPDATE change SET analyzed_at = detected_at, admin_events = 'skipped' WHERE analyzed_at IS NULL;

CREATE TABLE snapshot_resource (
    snapshot_id BIGINT NOT NULL,
    resource_id VARCHAR(255) NOT NULL,
    canonical_path VARCHAR(4000) NOT NULL,
    CONSTRAINT pk_snapshot_resource PRIMARY KEY (snapshot_id, resource_id),
    CONSTRAINT fk_snapshot_resource_snapshot FOREIGN KEY (snapshot_id) REFERENCES snapshot (id)
);

CREATE TABLE change_item (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    change_id BIGINT NOT NULL,
    seq INTEGER NOT NULL,
    category VARCHAR(16) NOT NULL,
    operation VARCHAR(16) NOT NULL,
    item_path TEXT NOT NULL,
    before_json TEXT,
    after_json TEXT,
    sentence VARCHAR(2000) NOT NULL,
    who_status VARCHAR(16) NOT NULL,
    CONSTRAINT fk_change_item_change FOREIGN KEY (change_id) REFERENCES change (id),
    CONSTRAINT uq_change_item_seq UNIQUE (change_id, seq),
    CONSTRAINT ck_change_item_category CHECK (category IN ('realm', 'permission', 'format')),
    CONSTRAINT ck_change_item_operation CHECK (operation IN ('added', 'removed', 'changed'))
);

CREATE TABLE change_event (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    change_id BIGINT NOT NULL,
    event_id VARCHAR(64) NOT NULL,
    event_time TIMESTAMP WITH TIME ZONE NOT NULL,
    operation_type VARCHAR(32) NOT NULL,
    resource_type VARCHAR(64),
    resource_path VARCHAR(2048),
    auth_realm_id VARCHAR(64),
    auth_client_id VARCHAR(64),
    auth_user_id VARCHAR(64),
    auth_ip_address VARCHAR(64),
    CONSTRAINT fk_change_event_change FOREIGN KEY (change_id) REFERENCES change (id),
    CONSTRAINT uq_change_event UNIQUE (change_id, event_id)
);

CREATE TABLE change_item_event (
    change_item_id BIGINT NOT NULL,
    change_event_id BIGINT NOT NULL,
    CONSTRAINT pk_change_item_event PRIMARY KEY (change_item_id, change_event_id),
    CONSTRAINT fk_change_item_event_item FOREIGN KEY (change_item_id) REFERENCES change_item (id),
    CONSTRAINT fk_change_item_event_event FOREIGN KEY (change_event_id) REFERENCES change_event (id)
);

CREATE TABLE problem (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    realm_id BIGINT NOT NULL,
    rule_id VARCHAR(64) NOT NULL,
    subject_key VARCHAR(512) NOT NULL,
    severity VARCHAR(16) NOT NULL,
    title VARCHAR(1000) NOT NULL,
    explanation TEXT NOT NULL,
    suggested_fix TEXT NOT NULL,
    resolve_data TEXT NOT NULL,
    state VARCHAR(16) NOT NULL,
    open_marker SMALLINT,
    resolution VARCHAR(16),
    resolved_reason VARCHAR(1000),
    opened_change_id BIGINT NOT NULL,
    opened_snapshot_id BIGINT NOT NULL,
    opened_at TIMESTAMP WITH TIME ZONE NOT NULL,
    resolved_change_id BIGINT,
    resolved_snapshot_id BIGINT,
    resolved_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT fk_problem_realm FOREIGN KEY (realm_id) REFERENCES realm (id),
    CONSTRAINT fk_problem_opened_change FOREIGN KEY (opened_change_id) REFERENCES change (id),
    CONSTRAINT fk_problem_opened_snapshot FOREIGN KEY (opened_snapshot_id) REFERENCES snapshot (id),
    CONSTRAINT fk_problem_resolved_change FOREIGN KEY (resolved_change_id) REFERENCES change (id),
    CONSTRAINT fk_problem_resolved_snapshot FOREIGN KEY (resolved_snapshot_id) REFERENCES snapshot (id),
    CONSTRAINT uq_problem_open UNIQUE (realm_id, rule_id, subject_key, open_marker),
    CONSTRAINT ck_problem_severity CHECK (severity IN ('danger', 'warning')),
    CONSTRAINT ck_problem_resolution CHECK (resolution IS NULL OR resolution IN ('fixed', 'replaced', 'accepted')),
    CONSTRAINT ck_problem_state CHECK (
        (state = 'open' AND open_marker IS NOT NULL AND open_marker = 1 AND resolved_at IS NULL
            AND resolved_change_id IS NULL AND resolution IS NULL)
        OR (state = 'resolved' AND open_marker IS NULL AND resolved_at IS NOT NULL AND resolution IS NOT NULL
            AND (resolved_change_id IS NOT NULL OR resolution = 'accepted')))
);

CREATE INDEX ix_problem_realm_state ON problem (realm_id, state, id);

CREATE TABLE problem_change_item (
    problem_id BIGINT NOT NULL,
    change_item_id BIGINT NOT NULL,
    CONSTRAINT pk_problem_change_item PRIMARY KEY (problem_id, change_item_id),
    CONSTRAINT fk_problem_change_item_problem FOREIGN KEY (problem_id) REFERENCES problem (id),
    CONSTRAINT fk_problem_change_item_item FOREIGN KEY (change_item_id) REFERENCES change_item (id)
);

CREATE TABLE notification (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    problem_id BIGINT NOT NULL,
    kind VARCHAR(16) NOT NULL,
    channel VARCHAR(16) NOT NULL,
    status VARCHAR(16) NOT NULL,
    attempts INTEGER DEFAULT 0 NOT NULL,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_attempt_at TIMESTAMP WITH TIME ZONE,
    last_error VARCHAR(2000),
    subject VARCHAR(998) NOT NULL,
    body TEXT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    sent_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT fk_notification_problem FOREIGN KEY (problem_id) REFERENCES problem (id),
    CONSTRAINT uq_notification UNIQUE (problem_id, kind, channel),
    CONSTRAINT ck_notification_kind CHECK (kind IN ('opened', 'resolved')),
    CONSTRAINT ck_notification_status CHECK (status IN ('pending', 'sent', 'failed')),
    CONSTRAINT ck_notification_sent CHECK ((status = 'sent') = (sent_at IS NOT NULL))
);

CREATE INDEX ix_notification_due ON notification (status, next_attempt_at, id);
