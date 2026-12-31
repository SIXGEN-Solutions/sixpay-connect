-- Durable Administration-owned coordination; no historical backfill.
CREATE TABLE administration_m2m_lifecycle_clients (
    client_id VARCHAR(128) PRIMARY KEY,
    partner_identifier VARCHAR(64) NOT NULL,
    revocation_reserved BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT ck_m2m_lifecycle_client_id CHECK (client_id ~ '^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$'),
    CONSTRAINT uq_m2m_lifecycle_owner UNIQUE (client_id, partner_identifier)
);
CREATE TABLE administration_m2m_lifecycle_operations (
    operation_id UUID PRIMARY KEY,
    client_id VARCHAR(128) NOT NULL,
    partner_identifier VARCHAR(64) NOT NULL,
    correlation_id VARCHAR(150) NOT NULL,
    actor_subject VARCHAR(150) NOT NULL,
    operation_type VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'RESERVED',
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (client_id, partner_identifier)
        REFERENCES administration_m2m_lifecycle_clients(client_id, partner_identifier),
    UNIQUE (client_id, correlation_id),
    CHECK (operation_type IN ('PROVISIONING','ACTIVATION','ENTITLEMENTS','ROTATION','REVOCATION')),
    CHECK (status IN ('RESERVED','IN_FLIGHT','UNRESOLVED','COMPLETED'))
);
CREATE UNIQUE INDEX ux_m2m_lifecycle_ordinary_active
    ON administration_m2m_lifecycle_operations(client_id)
    WHERE status <> 'COMPLETED' AND operation_type <> 'REVOCATION';
CREATE UNIQUE INDEX ux_m2m_lifecycle_revocation
    ON administration_m2m_lifecycle_operations(client_id)
    WHERE operation_type = 'REVOCATION';
