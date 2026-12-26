package com.sixpay.payment.application.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Payment-owned copy of the approved internal accounting input contract. */
public record PaymentT0AccountingFact(
        UUID eventId, Instant occurredAt, int schemaVersion, UUID paymentId,
        String publicPaymentReference, String partnerId, String financialInstitutionCode,
        String paymentStatus, String t0Outcome, String bankReference, Instant t0ObservedAt,
        LocalDate accountingBusinessDate, UUID financialSnapshotId, String financialSnapshotVersion,
        Instant financialSnapshotFinalizedAt, String debtorAccountReference, String creditorAccountReference,
        BigDecimal amount, String currency, Instant paymentOccurredAt, List<Entry> entries) {
    public static final String EVENT_TYPE = "payment.t0-finalized-for-accounting";
    public PaymentT0AccountingFact { entries = List.copyOf(entries); }
    public record Entry(UUID entrySnapshotId, int sequence, String direction, String accountReference,
            BigDecimal amount, String currency, Instant createdAt) { }
    @Override public String toString() { return "PaymentT0AccountingFact[protected]"; }
}
