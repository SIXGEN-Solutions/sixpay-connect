-- PROV-4B.3B: exclusive persisted claim for maintenance-only recovery.
-- V803/V804 remain immutable. A failed recovery retains RECOVERY_IN_FLIGHT.
ALTER TABLE administration_m2m_activation_operations
    ADD COLUMN recovery_actor_subject VARCHAR(150),
    ADD COLUMN recovery_started_at TIMESTAMPTZ;
ALTER TABLE administration_m2m_activation_operations
    DROP CONSTRAINT ck_administration_m2m_activation_status;
ALTER TABLE administration_m2m_activation_operations
    ADD CONSTRAINT ck_administration_m2m_activation_status CHECK
    (status IN ('STARTED', 'REMOTE_IN_FLIGHT', 'REMOTE_CONFIRMED',
                'SECURITY_IN_FLIGHT', 'UNKNOWN', 'COMPLETED', 'RECOVERY_IN_FLIGHT'));
