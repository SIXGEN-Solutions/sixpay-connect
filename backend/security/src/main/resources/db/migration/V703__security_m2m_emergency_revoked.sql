-- PROV-4C.3: irreversible local emergency access barrier (reinstatement requires a future approved procedure).
ALTER TABLE security_partner_machine_identities
    ADD COLUMN emergency_revoked BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX ix_security_machine_emergency_revoked
    ON security_partner_machine_identities(machine_subject)
    WHERE emergency_revoked = TRUE;
