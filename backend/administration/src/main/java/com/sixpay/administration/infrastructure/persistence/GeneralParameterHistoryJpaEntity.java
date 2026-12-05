package com.sixpay.administration.infrastructure.persistence;

import com.sixpay.administration.domain.model.GeneralParameterChange;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "general_parameter_history")
public class GeneralParameterHistoryJpaEntity {
    @Id @Column(name = "id", nullable = false) private UUID id;
    @Column(name = "type_code", nullable = false, length = 64) private String typeCode;
    @Column(name = "operation", nullable = false, length = 16) private String operation;
    @Column(name = "old_value", length = 256) private String oldValue;
    @Column(name = "new_value", nullable = false, length = 256) private String newValue;
    @Column(name = "old_description", length = 512) private String oldDescription;
    @Column(name = "new_description", length = 512) private String newDescription;
    @Column(name = "changed_by", nullable = false, length = 256) private String actor;
    @Column(name = "change_reason", nullable = false, length = 1024) private String reason;
    @Column(name = "changed_at", nullable = false) private Instant changedAt;
    @Column(name = "restored_from_history_id") private UUID restoredFromHistoryId;

    protected GeneralParameterHistoryJpaEntity() { }

    public GeneralParameterHistoryJpaEntity(GeneralParameterChange change) {
        this.id = change.id();
        this.typeCode = change.typeCode();
        this.operation = change.operation();
        this.oldValue = change.oldValue();
        this.newValue = change.newValue();
        this.oldDescription = change.oldDescription();
        this.newDescription = change.newDescription();
        this.actor = change.actor();
        this.reason = change.reason();
        this.changedAt = change.changedAt();
        this.restoredFromHistoryId = change.restoredFromHistoryId();
    }

    public GeneralParameterChange toDomain() {
        return new GeneralParameterChange(id, typeCode, operation, oldValue, newValue,
                oldDescription, newDescription, actor, reason, changedAt, restoredFromHistoryId);
    }
}
