-- PROV-1A: additive Security M2M audit. Do not edit V700.
-- The old USER event fields and rows remain compatible.
ALTER TABLE security_audit_events
    ADD COLUMN machine_subject VARCHAR(255),
    ADD COLUMN partner_identifier VARCHAR(64),
    ADD COLUMN correlation_id VARCHAR(150),
    ADD COLUMN outcome VARCHAR(32);

ALTER TABLE security_audit_events DROP CONSTRAINT ck_security_audit_event_type;
ALTER TABLE security_audit_events ADD CONSTRAINT ck_security_audit_event_type CHECK (
    event_type IN (
        'LOGIN_SUCCESS', 'LOGIN_FAILURE', 'LOGOUT', 'PASSWORD_CHANGED', 'PASSWORD_RESET',
        'ACCOUNT_LOCKED', 'OIDC_LOGIN_SUCCESS', 'OIDC_LOGIN_FAILURE',
        'IDENTITY_LINKED', 'IDENTITY_UNLINKED', 'AUTH_METHOD_ENABLED', 'AUTH_METHOD_DISABLED',
        'USER_CREATED', 'USER_UPDATED', 'USER_ENABLED', 'USER_DISABLED', 'USER_DELETED',
        'M2M_LINK_CREATED', 'M2M_LINK_DISABLED', 'M2M_LINK_REJECTED'
    )
);

-- Rejections can have an absent partner (e.g. unknown link on disable).
ALTER TABLE security_audit_events ADD CONSTRAINT ck_security_m2m_audit_target CHECK (
    event_type NOT IN ('M2M_LINK_CREATED', 'M2M_LINK_DISABLED', 'M2M_LINK_REJECTED') OR
    (NULLIF(BTRIM(machine_subject), '') IS NOT NULL
        AND NULLIF(BTRIM(correlation_id), '') IS NOT NULL
        AND NULLIF(BTRIM(outcome), '') IS NOT NULL
        AND (event_type = 'M2M_LINK_REJECTED' OR NULLIF(BTRIM(partner_identifier), '') IS NOT NULL))
);
CREATE INDEX ix_security_audit_m2m_subject_time
    ON security_audit_events(machine_subject, occurred_at DESC)
    WHERE machine_subject IS NOT NULL;
CREATE INDEX ix_security_audit_m2m_correlation
    ON security_audit_events(correlation_id)
    WHERE correlation_id IS NOT NULL;

COMMENT ON COLUMN security_audit_events.machine_subject IS 'Canonical non-secret machine subject for M2M administration audit.';
COMMENT ON COLUMN security_audit_events.partner_identifier IS 'Partner identifier targeted by M2M audit.';
COMMENT ON COLUMN security_audit_events.correlation_id IS 'Request correlation for M2M administration audit; never a credential.';
COMMENT ON COLUMN security_audit_events.outcome IS 'M2M operation outcome, distinct from event_type.';
