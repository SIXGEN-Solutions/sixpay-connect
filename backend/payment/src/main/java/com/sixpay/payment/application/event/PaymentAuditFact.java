package com.sixpay.payment.application.event;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

/** Minimal, versioned local delivery of an immutable Payment audit event. */
public record PaymentAuditFact(
        UUID evidenceId, UUID paymentId, String paymentReference, String eventType,
        String paymentStatus, long aggregateVersion, int eventSequence,
        String correlationId, Instant occurredAt, String financialInstitutionCode
) {
    public static final String EVENT_TYPE = "payment.audit-projection";
    public static final int SCHEMA_VERSION = 1;

    public UUID deliveryId() {
        return UUID.nameUUIDFromBytes((EVENT_TYPE + "|" + evidenceId)
                .getBytes(StandardCharsets.UTF_8));
    }
}
