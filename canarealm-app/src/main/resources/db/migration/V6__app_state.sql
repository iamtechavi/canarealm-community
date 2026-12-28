CREATE TABLE app_state (
    name VARCHAR(100) NOT NULL,
    text_value TEXT,
    time_value TIMESTAMP WITH TIME ZONE,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_app_state PRIMARY KEY (name),
    CONSTRAINT ck_app_state_value CHECK (text_value IS NOT NULL OR time_value IS NOT NULL)
);
