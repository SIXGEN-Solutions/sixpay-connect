-- PROV-4C.3: separate durable incident log. No mutation of V803-V805.
CREATE TABLE administration_m2m_emergency_revocations (
    client_id VARCHAR(128) PRIMARY KEY,
    partner_identifier VARCHAR(64) NOT NULL,
    correlation_id VARCHAR(150) NOT NULL UNIQUE,
    actor_subject VARCHAR(150) NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_administration_m2m_emergency_revocation_status
        CHECK (status IN ('STARTED', 'SECURITY_CONFIRMED', 'REMOTE_IN_FLIGHT', 'COMPLETED'))
);
