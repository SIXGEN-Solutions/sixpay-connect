package com.sixpay.payment.api.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class PaymentQueryResponses {

    private PaymentQueryResponses() {
    }

    public record MoneyResponse(BigDecimal amount, String currency) {}
    public record MaskedAccountResponse(String reference, String maskedValue) {}

    public record PaymentSummaryResponse(
            UUID paymentId,
            String paymentReference,
            String tresorPayRequestId,
            UUID observedCustomerId,
            String financialInstitutionCode,
            MaskedAccountResponse debtorAccount,
            MoneyResponse amount,
            String status,
            String reasonCode,
            Instant createdAt,
            Instant updatedAt,
            Instant finalizedAt
    ) {}

    public record PaymentSearchPageResponse(
            List<PaymentSummaryResponse> items,
            int size,
            boolean hasMore,
            String nextCursor,
            Instant snapshotAt
    ) {}

    public record BankingVerificationResponse(
            String verificationId,
            String outcome,
            List<String> reasonCodes,
            Instant observedAt
    ) {}

    public record PostingResponse(
            String bankPostingReference,
            String outcome,
            Instant observedAt
    ) {}

    public record TfjResponse(
            String status,
            LocalDate businessDate,
            Instant confirmedAt
    ) {}

    public record NotificationResponse(
            String type,
            String status,
            UUID eventId,
            Instant lastAttemptAt
    ) {}

    public record ReversalResponse(
            String status,
            String reversalReference,
            Instant observedAt
    ) {}

    public record FinancialEntryResponse(UUID entrySnapshotId, int sequence, String direction,
                                         String agency, String maskedAccount, MoneyResponse amount, String accountReference) {
        public FinancialEntryResponse(UUID entrySnapshotId, int sequence, String direction,
                                      String agency, String maskedAccount, MoneyResponse amount) {
            this(entrySnapshotId, sequence, direction, agency, maskedAccount, amount, null);
        }

        @Override
        public String toString() {
            return "FinancialEntryResponse[entrySnapshotId=" + entrySnapshotId + ", sequence=" + sequence
                    + ", direction=" + direction + ", agency=" + agency + ", maskedAccount=" + maskedAccount
                    + ", amount=" + amount + "]";
        }
    }

    public record FinancialLedgerResponse(String snapshotVersion, String operationCode, String originBranch,
                                          String bankEventNumber, LocalDate accountingDate, LocalDate operationDate,
                                          MoneyResponse debitTotal, MoneyResponse creditTotal,
                                          List<FinancialEntryResponse> entries) {}

    public record FinancialDetailsResponse(
            UUID snapshotId, MoneyResponse principal, MoneyResponse commission,
            MoneyResponse tax, MoneyResponse total, String commissionMode,
            BigDecimal commissionValue, BigDecimal taxRate, FinancialLedgerResponse ledger
    ) {
        public FinancialDetailsResponse(UUID snapshotId, MoneyResponse principal, MoneyResponse commission,
                MoneyResponse tax, MoneyResponse total, String commissionMode, BigDecimal commissionValue,
                BigDecimal taxRate) {
            this(snapshotId, principal, commission, tax, total, commissionMode, commissionValue, taxRate, null);
        }
    }

    public record PaymentDetailResponse(
            UUID paymentId,
            String paymentReference,
            String tresorPayRequestId,
            UUID observedCustomerId,
            String financialInstitutionCode,
            MaskedAccountResponse debtorAccount,
            MoneyResponse amount,
            String status,
            String reasonCode,
            Instant createdAt,
            Instant updatedAt,
            Instant finalizedAt,
            UUID correlationId,
            long aggregateVersion,
            BankingVerificationResponse bankingVerification,
            PostingResponse posting,
            TfjResponse tfj,
            List<NotificationResponse> notifications,
            ReversalResponse reversal,
            FinancialDetailsResponse financialDetails
    ) {
        public PaymentDetailResponse(
                UUID paymentId,
                String paymentReference,
                String tresorPayRequestId,
                UUID observedCustomerId,
                String financialInstitutionCode,
                MaskedAccountResponse debtorAccount,
                MoneyResponse amount,
                String status,
                String reasonCode,
                Instant createdAt,
                Instant updatedAt,
                Instant finalizedAt,
                UUID correlationId,
                long aggregateVersion,
                BankingVerificationResponse bankingVerification,
                PostingResponse posting,
                TfjResponse tfj,
                List<NotificationResponse> notifications,
                ReversalResponse reversal
        ) {
            this(paymentId, paymentReference, tresorPayRequestId, observedCustomerId, financialInstitutionCode, debtorAccount, amount, status, reasonCode, createdAt, updatedAt, finalizedAt, correlationId, aggregateVersion, bankingVerification, posting, tfj, notifications, reversal, null);
        }
    }
}
