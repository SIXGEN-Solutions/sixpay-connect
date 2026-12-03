package com.sixpay.administration.domain.model;

import java.time.Instant;
import java.util.UUID;

public record GeneralParameterChange(
        UUID id, String typeCode, String operation,
        String oldValue, String newValue,
        String oldDescription, String newDescription,
        String actor, String reason, Instant changedAt,
        UUID restoredFromHistoryId
) {
    // Preserve source compatibility for existing CREATE/UPDATE call sites.
    public GeneralParameterChange(UUID id, String typeCode, String operation,
            String oldValue, String newValue, String oldDescription, String newDescription,
            String actor, String reason, Instant changedAt) {
        this(id, typeCode, operation, oldValue, newValue, oldDescription, newDescription,
                actor, reason, changedAt, null);
    }
}
