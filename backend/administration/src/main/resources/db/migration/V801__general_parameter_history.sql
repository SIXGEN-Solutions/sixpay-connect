-- Additive audit history. The existing general_parameter table remains unchanged.
CREATE TABLE general_parameter_history (
    id UUID PRIMARY KEY,
    type_code VARCHAR(64) NOT NULL,
    operation VARCHAR(16) NOT NULL,
    old_value VARCHAR(256),
    new_value VARCHAR(256) NOT NULL,
    old_description VARCHAR(512),
    new_description VARCHAR(512),
    changed_by VARCHAR(256) NOT NULL,
    change_reason VARCHAR(1024) NOT NULL,
    changed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_general_parameter_history_operation CHECK (operation IN ('CREATE', 'UPDATE')),
    CONSTRAINT fk_general_parameter_history_parameter
        FOREIGN KEY (type_code) REFERENCES general_parameter(type_code) ON DELETE RESTRICT
);
CREATE INDEX idx_general_parameter_history_code_date
    ON general_parameter_history(type_code, changed_at DESC);
CREATE INDEX idx_general_parameter_history_date
    ON general_parameter_history(changed_at DESC);

-- Append-only audit records: application accounts cannot alter previously recorded history.
CREATE FUNCTION reject_general_parameter_history_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'general_parameter_history is append-only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_general_parameter_history_append_only
BEFORE UPDATE OR DELETE ON general_parameter_history
FOR EACH ROW EXECUTE FUNCTION reject_general_parameter_history_mutation();
