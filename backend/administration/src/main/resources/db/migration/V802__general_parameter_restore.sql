-- Lot 2: RESTORE is a new audited operation. Never edit the delivered V801 migration.
ALTER TABLE general_parameter_history
    DROP CONSTRAINT ck_general_parameter_history_operation;
ALTER TABLE general_parameter_history
    ADD CONSTRAINT ck_general_parameter_history_operation
        CHECK (operation IN ('CREATE', 'UPDATE', 'RESTORE'));

-- Exact source event. Nullable to preserve pre-existing CREATE / UPDATE entries.
ALTER TABLE general_parameter_history
    ADD COLUMN restored_from_history_id UUID NULL;
ALTER TABLE general_parameter_history
    ADD CONSTRAINT fk_general_parameter_history_restore_source
        FOREIGN KEY (restored_from_history_id) REFERENCES general_parameter_history(id)
        ON DELETE RESTRICT;
ALTER TABLE general_parameter_history
    ADD CONSTRAINT ck_general_parameter_history_restore_source
        CHECK ((operation = 'RESTORE' AND restored_from_history_id IS NOT NULL)
            OR (operation <> 'RESTORE' AND restored_from_history_id IS NULL));
