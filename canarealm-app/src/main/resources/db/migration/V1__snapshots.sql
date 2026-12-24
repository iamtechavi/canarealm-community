CREATE TABLE realm (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    server_url VARCHAR(2048) NOT NULL,
    name VARCHAR(255) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_realm_server_url_name UNIQUE (server_url, name)
);

CREATE TABLE snapshot (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    realm_id BIGINT NOT NULL,
    captured_at TIMESTAMP WITH TIME ZONE NOT NULL,
    hash VARCHAR(64) NOT NULL,
    content TEXT NOT NULL,
    CONSTRAINT fk_snapshot_realm FOREIGN KEY (realm_id) REFERENCES realm (id)
);

CREATE INDEX ix_snapshot_realm_id ON snapshot (realm_id, id);

CREATE TABLE change (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    realm_id BIGINT NOT NULL,
    previous_snapshot_id BIGINT NOT NULL,
    new_snapshot_id BIGINT NOT NULL,
    detected_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_change_realm FOREIGN KEY (realm_id) REFERENCES realm (id),
    CONSTRAINT fk_change_previous_snapshot FOREIGN KEY (previous_snapshot_id) REFERENCES snapshot (id),
    CONSTRAINT fk_change_new_snapshot FOREIGN KEY (new_snapshot_id) REFERENCES snapshot (id),
    CONSTRAINT uq_change_new_snapshot UNIQUE (new_snapshot_id)
);

CREATE INDEX ix_change_realm_id ON change (realm_id, id);

CREATE TABLE check_run (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    realm_id BIGINT NOT NULL,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at TIMESTAMP WITH TIME ZONE,
    outcome VARCHAR(16),
    snapshot_id BIGINT,
    error_message VARCHAR(2000),
    CONSTRAINT fk_check_run_realm FOREIGN KEY (realm_id) REFERENCES realm (id),
    CONSTRAINT fk_check_run_snapshot FOREIGN KEY (snapshot_id) REFERENCES snapshot (id),
    CONSTRAINT ck_check_run_outcome CHECK (outcome IN ('unchanged', 'changed', 'failed'))
);

CREATE INDEX ix_check_run_realm_id ON check_run (realm_id, id);
