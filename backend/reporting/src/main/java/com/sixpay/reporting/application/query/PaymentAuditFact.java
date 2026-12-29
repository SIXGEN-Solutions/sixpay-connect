package com.sixpay.reporting.application.query;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Reporting-owned minimized evidence, not a Payment aggregate or provider payload. */
public record PaymentAuditFact(
        UUID evidenceId, UUID paymentId, String paymentReference, String eventType,
        String paymentStatus, long aggregateVersion, int eventSequence,
        UUID correlationId, Instant occurredAt, String financialInstitutionCode
) {
    public PaymentAuditFact {
        Objects.requireNonNull(evidenceId);
        Objects.requireNonNull(paymentId);
        Objects.requireNonNull(correlationId);
        Objects.requireNonNull(occurredAt);
        if (paymentReference == null || !paymentReference.matches("PAY-[0-9A-HJKMNP-TV-Z]{26}")
                || eventType == null || !eventType.matches("Payment[A-Za-z0-9]{1,57}|TreasuryIntegrationConfirmed")
                || paymentStatus == null || !paymentStatus.matches("[A-Z_]{1,48}")
                || aggregateVersion < 1 || eventSequence < 1
                || (financialInstitutionCode != null && (!financialInstitutionCode.matches("[A-Z0-9][A-Z0-9_-]{1,31}")))) {
            throw new IllegalArgumentException("Invalid Payment audit evidence");
        }
    }
}
