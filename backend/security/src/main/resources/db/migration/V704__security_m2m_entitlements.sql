-- Authoritative Security M2M entitlement foundation. Additive; no historical grants.
CREATE TABLE security_m2m_entitlement_policies (
    machine_identity_id UUID PRIMARY KEY REFERENCES security_partner_machine_identities(id),
    version BIGINT NOT NULL CHECK (version >= 0),
    projection_status VARCHAR(16) NOT NULL CHECK (projection_status IN ('CONFIRMED','PENDING','UNKNOWN','DRIFT')),
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_security_m2m_entitlement_initial CHECK (version <> 0 OR projection_status = 'CONFIRMED')
);

CREATE TABLE security_m2m_entitlement_scopes (
    machine_identity_id UUID NOT NULL REFERENCES security_m2m_entitlement_policies(machine_identity_id),
    scope_kind VARCHAR(16) NOT NULL CHECK (scope_kind IN ('DESIRED','EFFECTIVE')),
    scope VARCHAR(64) NOT NULL CHECK (scope IN ('payment.read','payment.initiate',
        'payment.confirmation.read','payment.confirmation.verify','payment.confirmation.resend')),
    PRIMARY KEY (machine_identity_id, scope_kind, scope)
);

CREATE TABLE security_m2m_entitlement_operations (
    machine_identity_id UUID NOT NULL REFERENCES security_m2m_entitlement_policies(machine_identity_id),
    correlation_id VARCHAR(150) NOT NULL CHECK (NULLIF(BTRIM(correlation_id), '') IS NOT NULL),
    expected_version BIGINT NOT NULL CHECK (expected_version >= 0 AND expected_version < 9223372036854775807),
    target_version BIGINT NOT NULL CHECK (target_version = expected_version + 1),
    partner_identifier VARCHAR(64) NOT NULL CHECK (NULLIF(BTRIM(partner_identifier), '') IS NOT NULL),
    actor_subject VARCHAR(150) NOT NULL CHECK (NULLIF(BTRIM(actor_subject), '') IS NOT NULL),
    reason VARCHAR(500) NOT NULL CHECK (NULLIF(BTRIM(reason), '') IS NOT NULL),
    canonical_request TEXT NOT NULL CHECK (NULLIF(BTRIM(canonical_request), '') IS NOT NULL),
    projection_status VARCHAR(16) NOT NULL CHECK (projection_status IN ('CONFIRMED','PENDING','UNKNOWN','DRIFT')),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL CHECK (updated_at >= created_at),
    PRIMARY KEY (machine_identity_id, correlation_id),
    CONSTRAINT uk_security_m2m_entitlement_target_version UNIQUE (machine_identity_id, target_version)
);
CREATE UNIQUE INDEX ux_security_m2m_entitlement_open_operation
    ON security_m2m_entitlement_operations(machine_identity_id)
    WHERE projection_status IN ('PENDING','UNKNOWN','DRIFT');

-- Request evidence is immutable; confirmed outcomes cannot be rewritten. No deletion of evidence.
CREATE FUNCTION security_protect_m2m_entitlement_operation() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'M2M entitlement operation is immutable evidence' USING ERRCODE = '55000';
    END IF;
    IF OLD.projection_status = 'CONFIRMED' OR
       ROW(NEW.machine_identity_id, NEW.correlation_id, NEW.expected_version, NEW.target_version,
           NEW.partner_identifier, NEW.actor_subject, NEW.reason, NEW.canonical_request, NEW.created_at)
       IS DISTINCT FROM
       ROW(OLD.machine_identity_id, OLD.correlation_id, OLD.expected_version, OLD.target_version,
           OLD.partner_identifier, OLD.actor_subject, OLD.reason, OLD.canonical_request, OLD.created_at) THEN
        RAISE EXCEPTION 'M2M entitlement request or confirmed outcome is immutable' USING ERRCODE = '55000';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_security_m2m_entitlement_operation_immutable
    BEFORE UPDATE OR DELETE ON security_m2m_entitlement_operations
    FOR EACH ROW EXECUTE FUNCTION security_protect_m2m_entitlement_operation();

-- Preserve V702 audit vocabulary and target invariants; extend them in lockstep with the Java enum.
ALTER TABLE security_audit_events DROP CONSTRAINT ck_security_audit_event_type;
ALTER TABLE security_audit_events ADD CONSTRAINT ck_security_audit_event_type CHECK (
    event_type IN ('LOGIN_SUCCESS','LOGIN_FAILURE','LOGOUT','PASSWORD_CHANGED','PASSWORD_RESET',
        'ACCOUNT_LOCKED','OIDC_LOGIN_SUCCESS','OIDC_LOGIN_FAILURE','IDENTITY_LINKED',
        'IDENTITY_UNLINKED','AUTH_METHOD_ENABLED','AUTH_METHOD_DISABLED','USER_CREATED',
        'USER_UPDATED','USER_ENABLED','USER_DISABLED','USER_DELETED','M2M_LINK_CREATED',
        'M2M_LINK_DISABLED','M2M_LINK_ENABLED','M2M_LINK_REJECTED',
        'M2M_ENTITLEMENT_REPLACE_RESERVED','M2M_ENTITLEMENT_REMOVED','M2M_ENTITLEMENT_GRANTED',
        'M2M_ENTITLEMENT_PROJECTION_RESULT')
);
ALTER TABLE security_audit_events DROP CONSTRAINT ck_security_m2m_audit_target;
ALTER TABLE security_audit_events ADD CONSTRAINT ck_security_m2m_audit_target CHECK (
    event_type NOT IN ('M2M_LINK_CREATED','M2M_LINK_DISABLED','M2M_LINK_ENABLED','M2M_LINK_REJECTED',
        'M2M_ENTITLEMENT_REPLACE_RESERVED','M2M_ENTITLEMENT_REMOVED','M2M_ENTITLEMENT_GRANTED',
        'M2M_ENTITLEMENT_PROJECTION_RESULT')
    OR (NULLIF(BTRIM(machine_subject), '') IS NOT NULL
        AND NULLIF(BTRIM(correlation_id), '') IS NOT NULL
        AND NULLIF(BTRIM(outcome), '') IS NOT NULL
        AND (event_type = 'M2M_LINK_REJECTED' OR NULLIF(BTRIM(partner_identifier), '') IS NOT NULL))
);
ALTER TABLE security_audit_events ADD CONSTRAINT ck_security_m2m_entitlement_audit_actor CHECK (
    event_type NOT IN ('M2M_ENTITLEMENT_REPLACE_RESERVED','M2M_ENTITLEMENT_REMOVED',
        'M2M_ENTITLEMENT_GRANTED','M2M_ENTITLEMENT_PROJECTION_RESULT')
    OR (NULLIF(BTRIM(actor_subject), '') IS NOT NULL AND NULLIF(BTRIM(detail), '') IS NOT NULL)
);
COMMENT ON TABLE security_m2m_entitlement_policies IS 'Authoritative Security policy, no implicit grants and no secrets.';
COMMENT ON TABLE security_m2m_entitlement_operations IS 'Immutable request evidence and confirmed result; correlation links the Security audit to the business reason. No credentials.';
