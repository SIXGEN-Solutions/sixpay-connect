-- Additive audit vocabulary for controlled M2M revocation reconciliation.
ALTER TABLE security_audit_events DROP CONSTRAINT ck_security_audit_event_type;
ALTER TABLE security_audit_events ADD CONSTRAINT ck_security_audit_event_type CHECK (
    event_type IN ('LOGIN_SUCCESS','LOGIN_FAILURE','LOGOUT','PASSWORD_CHANGED','PASSWORD_RESET',
        'ACCOUNT_LOCKED','OIDC_LOGIN_SUCCESS','OIDC_LOGIN_FAILURE','IDENTITY_LINKED',
        'IDENTITY_UNLINKED','AUTH_METHOD_ENABLED','AUTH_METHOD_DISABLED','USER_CREATED',
        'USER_UPDATED','USER_ENABLED','USER_DISABLED','USER_DELETED','M2M_LINK_CREATED',
        'M2M_LINK_DISABLED','M2M_LINK_ENABLED','M2M_LINK_REJECTED',
        'M2M_ENTITLEMENT_REPLACE_RESERVED','M2M_ENTITLEMENT_REMOVED','M2M_ENTITLEMENT_GRANTED',
        'M2M_ENTITLEMENT_PROJECTION_RESULT','M2M_REVOCATION_RECONCILED')
);
ALTER TABLE security_audit_events DROP CONSTRAINT ck_security_m2m_audit_target;
ALTER TABLE security_audit_events ADD CONSTRAINT ck_security_m2m_audit_target CHECK (
    event_type NOT IN ('M2M_LINK_CREATED','M2M_LINK_DISABLED','M2M_LINK_ENABLED','M2M_LINK_REJECTED',
        'M2M_ENTITLEMENT_REPLACE_RESERVED','M2M_ENTITLEMENT_REMOVED','M2M_ENTITLEMENT_GRANTED',
        'M2M_ENTITLEMENT_PROJECTION_RESULT','M2M_REVOCATION_RECONCILED')
    OR (NULLIF(BTRIM(machine_subject), '') IS NOT NULL
        AND NULLIF(BTRIM(correlation_id), '') IS NOT NULL
        AND NULLIF(BTRIM(outcome), '') IS NOT NULL
        AND (event_type = 'M2M_LINK_REJECTED' OR NULLIF(BTRIM(partner_identifier), '') IS NOT NULL))
);
ALTER TABLE security_audit_events ADD CONSTRAINT ck_security_m2m_revocation_reconciliation_audit CHECK (
    event_type <> 'M2M_REVOCATION_RECONCILED' OR (
        NULLIF(BTRIM(actor_subject), '') IS NOT NULL
        AND provider IS NOT NULL AND provider = 'KEYCLOAK'
        AND outcome IS NOT NULL AND outcome IN ('ABSENT','DISABLED')
        AND NULLIF(BTRIM(detail), '') IS NOT NULL
        AND target_user_id IS NULL AND username IS NULL
    )
);
