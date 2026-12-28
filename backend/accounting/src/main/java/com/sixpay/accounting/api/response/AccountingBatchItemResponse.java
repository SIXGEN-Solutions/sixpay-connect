package com.sixpay.accounting.api.response;

import com.sixpay.accounting.domain.model.AccountingBatchItem;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

public record AccountingBatchItemResponse(
        UUID paymentId,
        String publicPaymentReference,
        String partnerId,
        BigDecimal amount,
        String currency,
        Instant paymentOccurredAt,
        LocalDate paymentBusinessDate,
        String bankPostingReference,
        String tresorPayStatus,
        Instant tresorPayStatusCheckedAt,
        String status,
        UUID financialSnapshotId,
        String financialSnapshotVersion,
        List<EntryResponse> entries
) {
    private static final Pattern CANONICAL_ACCOUNT = Pattern.compile("([0-9]+)-([0-9]+)-([0-9]+)");

    public record EntryResponse(UUID entrySnapshotId, int sequence, String direction,
                                String maskedAccount, BigDecimal amount, String currency, String accountReference) {
        public EntryResponse(UUID entrySnapshotId, int sequence, String direction,
                             String maskedAccount, BigDecimal amount, String currency) {
            this(entrySnapshotId, sequence, direction, maskedAccount, amount, currency, null);
        }

        @Override
        public String toString() {
            return "EntryResponse[entrySnapshotId=" + entrySnapshotId + ", sequence=" + sequence
                    + ", direction=" + direction + ", maskedAccount=" + maskedAccount
                    + ", amount=" + amount + ", currency=" + currency + "]";
        }
    }

    private static String mask(String reference) {
        // Keep the agency and at most the last four NCP digits, never the full NCP or key.
        if (reference == null) return "Compte masqué";
        var matcher = CANONICAL_ACCOUNT.matcher(reference);
        if (!matcher.matches()) return "Compte masqué";
        String number = matcher.group(2);
        int visible = Math.min(4, Math.max(0, number.length() - 4));
        return matcher.group(1) + "-****" + number.substring(number.length() - visible) + "-**";
    }

    public AccountingBatchItemResponse(UUID paymentId, String publicPaymentReference, String partnerId,
            BigDecimal amount, String currency, Instant paymentOccurredAt, LocalDate paymentBusinessDate,
            String bankPostingReference, String tresorPayStatus, Instant tresorPayStatusCheckedAt,
            String status) {
        this(paymentId, publicPaymentReference, partnerId, amount, currency, paymentOccurredAt,
                paymentBusinessDate, bankPostingReference, tresorPayStatus, tresorPayStatusCheckedAt,
                status, null, null, null);
    }

    public static AccountingBatchItemResponse from(AccountingBatchItem item) {
        return from(item, false);
    }

    static AccountingBatchItemResponse from(AccountingBatchItem item, boolean discloseLedgerAccounts) {
        return new AccountingBatchItemResponse(
                item.paymentId(),
                item.publicPaymentReference(),
                item.partnerId(),
                item.amount(),
                item.currency().getCurrencyCode(),
                item.paymentOccurredAt(),
                item.paymentBusinessDate(),
                item.bankPostingReference(),
                item.tresorPayStatus(),
                item.tresorPayStatusCheckedAt(),
                item.status().name(),
                item.financialSnapshotId(),
                item.financialSnapshotVersion(),
                item.hasFinancialSnapshotEvidence() ? item.entries().stream()
                        .sorted(Comparator.comparingInt(e -> e.sequence()))
                        .map(e -> new EntryResponse(e.entrySnapshotId(), e.sequence(), e.direction(),
                                mask(e.accountReference()), e.amount(), e.currency().getCurrencyCode(),
                                discloseLedgerAccounts ? e.accountReference() : null))
                        .toList() : null
        );
    }
}
