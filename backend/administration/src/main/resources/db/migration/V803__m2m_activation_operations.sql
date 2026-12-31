-- PROV-4B: durable operation ownership belongs to Administration.
CREATE TABLE administration_m2m_activation_operations (
    client_id VARCHAR(128) PRIMARY KEY,
    partner_identifier VARCHAR(64) NOT NULL,
    correlation_id VARCHAR(150) NOT NULL UNIQUE,
    actor_subject VARCHAR(150) NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_administration_m2m_activation_status CHECK
        (status IN ('STARTED', 'REMOTE_CONFIRMED', 'UNKNOWN', 'COMPLETED'))
);
CREATE INDEX ix_administration_m2m_activation_status
    ON administration_m2m_activation_operations(status, updated_at);
