-- PROV-4B.1: additive states for exclusive, committed claims before mutations.
-- No new schema objects or external operations. Existing V803 stays immutable.
ALTER TABLE administration_m2m_activation_operations
    DROP CONSTRAINT ck_administration_m2m_activation_status;
ALTER TABLE administration_m2m_activation_operations
    ADD CONSTRAINT ck_administration_m2m_activation_status CHECK
    (status IN ('STARTED', 'REMOTE_IN_FLIGHT', 'REMOTE_CONFIRMED',
                'SECURITY_IN_FLIGHT', 'UNKNOWN', 'COMPLETED'));
