-- PROV-4C.5 local-only: durable no-retry operation claim; no secret values or vault references stored.
CREATE TABLE administration_m2m_secret_rotations (
    client_id VARCHAR(128) NOT NULL,
    partner_identifier VARCHAR(64) NOT NULL,
    correlation_id VARCHAR(150) PRIMARY KEY,
    actor_subject VARCHAR(150) NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_administration_m2m_secret_rotation_status CHECK (
        status IN ('STARTED', 'REMOTE_IN_FLIGHT', 'DELIVERY_IN_FLIGHT',
                   'OVERLAP_CONFIRMED', 'FINALIZE_IN_FLIGHT', 'COMPLETED'))
);
-- Only one incomplete operation at a time; a completed incident is immutable history.
CREATE UNIQUE INDEX ux_administration_m2m_secret_rotation_active
    ON administration_m2m_secret_rotations(client_id) WHERE status <> 'COMPLETED';
CREATE INDEX ix_administration_m2m_secret_rotation_status
    ON administration_m2m_secret_rotations(status, updated_at);
