-- D12 operator recovery; preserve all V808 data and uniqueness constraints.
ALTER TABLE administration_m2m_lifecycle_operations
    DROP CONSTRAINT administration_m2m_lifecycle_operations_status_check;
ALTER TABLE administration_m2m_lifecycle_operations
    ADD CONSTRAINT ck_m2m_lifecycle_recovery_state
    CHECK (status IN ('RESERVED','IN_FLIGHT','UNRESOLVED','COMPLETED','RECOVERY_IN_FLIGHT'));
