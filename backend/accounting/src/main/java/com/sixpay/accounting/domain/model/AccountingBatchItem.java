package com.sixpay.accounting.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public record AccountingBatchItem(
        UUID paymentId,
        String publicPaymentReference,
        String partnerId,
        BigDecimal amount,
        Currency currency,
        Instant paymentOccurredAt,
        LocalDate paymentBusinessDate,
        String bankPostingReference,
        String tresorPayStatus,
        Instant tresorPayStatusCheckedAt,
        AccountingBatchItemStatus status,
        UUID financialSnapshotId,
        String financialSnapshotVersion,
        Instant financialSnapshotFinalizedAt,
        String debtorAccountReference,
        String creditorAccountReference,
        List<AccountingBatchItemEntry> entries
) {
    public AccountingBatchItem {
        paymentId = Objects.requireNonNull(paymentId, "paymentId");
        publicPaymentReference = required(publicPaymentReference, "publicPaymentReference");
        partnerId = required(partnerId, "partnerId");
        amount = Objects.requireNonNull(amount, "amount");
        if (amount.signum() <= 0) throw new IllegalArgumentException("amount must be positive");
        currency = Objects.requireNonNull(currency, "currency");
        paymentOccurredAt = Objects.requireNonNull(paymentOccurredAt, "paymentOccurredAt");
        paymentBusinessDate = Objects.requireNonNull(paymentBusinessDate, "paymentBusinessDate");
        bankPostingReference = required(bankPostingReference, "bankPostingReference");
        tresorPayStatus = required(tresorPayStatus, "tresorPayStatus");
        tresorPayStatusCheckedAt = Objects.requireNonNull(tresorPayStatusCheckedAt, "tresorPayStatusCheckedAt");
        status = Objects.requireNonNull(status, "status");
        financialSnapshotId = Objects.requireNonNull(financialSnapshotId, "financialSnapshotId");
        financialSnapshotVersion = required(financialSnapshotVersion, "financialSnapshotVersion");
        financialSnapshotFinalizedAt = Objects.requireNonNull(financialSnapshotFinalizedAt, "financialSnapshotFinalizedAt");
        debtorAccountReference = required(debtorAccountReference, "debtorAccountReference");
        creditorAccountReference = required(creditorAccountReference, "creditorAccountReference");
        entries = List.copyOf(Objects.requireNonNull(entries, "entries"));

        AccountingFrozenEntries.validate(financialSnapshotVersion, debtorAccountReference,
                creditorAccountReference, amount, currency, financialSnapshotFinalizedAt, entries);
    }

    public static AccountingBatchItem from(AccountingCandidateProjection candidate) {
        Objects.requireNonNull(candidate, "candidate");
        var evidence = Objects.requireNonNull(candidate.tresorPayStatusEvidence(), "tresorPayStatusEvidence");
        return new AccountingBatchItem(
                candidate.paymentId(), candidate.publicPaymentReference(), candidate.partnerId(),
                candidate.amount(), candidate.currency(), candidate.paymentOccurredAt(),
                candidate.accountingBusinessDate(), candidate.bankReference(), evidence.providerStatus(),
                evidence.checkedAt(), AccountingBatchItemStatus.PENDING,
                candidate.financialSnapshotId(), candidate.financialSnapshotVersion(),
                candidate.financialSnapshotFinalizedAt(), candidate.debtorAccountReference(),
                candidate.creditorAccountReference(), candidate.entries().stream()
                        .map(entry -> new AccountingBatchItemEntry(
                                entry.entrySnapshotId(), entry.sequence(), entry.direction(),
                                entry.accountReference(), entry.amount(), entry.currency(), entry.createdAt()))
                        .toList());
    }

    public boolean hasFinancialSnapshotEvidence() { return financialSnapshotId != null; }

    public AccountingBatchItem withStatus(AccountingBatchItemStatus newStatus) {
        return new AccountingBatchItem(
                paymentId, publicPaymentReference, partnerId, amount, currency,
                paymentOccurredAt, paymentBusinessDate, bankPostingReference,
                tresorPayStatus, tresorPayStatusCheckedAt,
                Objects.requireNonNull(newStatus, "newStatus"), financialSnapshotId,
                financialSnapshotVersion, financialSnapshotFinalizedAt,
                debtorAccountReference, creditorAccountReference, entries);
    }

    private static String required(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value.strip();
    }

}
