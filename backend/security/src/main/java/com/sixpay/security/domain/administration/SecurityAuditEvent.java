package com.sixpay.security.domain.administration;

import java.time.Instant;
import java.util.UUID;

public record SecurityAuditEvent(
        SecurityAuditEventType eventType,
        String actorSubject,
        UUID targetUserId,
        String username,
        String provider,
        String detail,
        Instant occurredAt,
        String machineSubject,
        String partnerIdentifier,
        String correlationId,
        String outcome
) {
    /** Preserve all existing USER audit call sites. */
    public SecurityAuditEvent(SecurityAuditEventType eventType, String actorSubject,
            UUID targetUserId, String username, String provider, String detail, Instant occurredAt) {
        this(eventType, actorSubject, targetUserId, username, provider, detail,
                occurredAt, null, null, null, null);
    }
}
