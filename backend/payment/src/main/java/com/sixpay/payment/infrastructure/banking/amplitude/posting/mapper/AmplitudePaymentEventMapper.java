package com.sixpay.payment.infrastructure.banking.amplitude.posting.mapper;

import com.sixpay.payment.domain.model.financial.FinancialSnapshotStatus;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEventSnapshot;
import com.sixpay.payment.infrastructure.banking.amplitude.posting.dto.AmplitudePaymentEventRequest;
import com.sixpay.payment.infrastructure.banking.amplitude.posting.dto.AmplitudePaymentProviderEvent;

import java.util.Objects;

/** Owns the ONLY mapping from finalized SIXPAY financial snapshot to Regional T0 wire DTO. */
public final class AmplitudePaymentEventMapper {

    /**
     * Dedicated v2 mapping for an already authorized financial snapshot.
     * DEV and nature must be resolved from approved banking evidence before activation.
     * The existing wire envelope represents one BKEVE; BKMVTI entries remain for T1.
     */
    public AmplitudePaymentEventRequest toV2Request(
            PaymentFinancialEventSnapshot snapshot,
            AmplitudePaymentEventMappingContext context,
            String bankCurrency
    ) {
        Objects.requireNonNull(snapshot, "Financial event snapshot");
        Objects.requireNonNull(context, "Banking mapping context");
        if (!PaymentFinancialEventSnapshot.MULTI_ENTRY_VERSION.equals(snapshot.snapshotVersion())
                || snapshot.status() != FinancialSnapshotStatus.FINALIZED) {
            throw new IllegalArgumentException("Finalized v2 financial snapshot required");
        }
        // The observed contract establishes XAF -> 001 only. Do not assume other DEV codes.
        if (!"XAF".equals(snapshot.requestedAmount().currency().getCurrencyCode())
                || !"001".equals(bankCurrency) || !"VIRPAY".equals(context.nature())) {
            throw new IllegalArgumentException("Bank currency or nature is not qualified for T0");
        }
        var frozen = Objects.requireNonNull(snapshot.bankingDetails(), "Frozen banking event details");
        var debit = snapshot.entries().getFirst();
        var creditAmount = snapshot.requestedAmount().amount();
        var debitAmount = debit.amount().amount();
        if (!context.operationCode().equals(frozen.operationCode())
                || !context.technicalUser().equals(frozen.technicalUser())
                || (frozen.nature() != null && !context.nature().equals(frozen.nature()))
                || frozen.eventLabel() == null || frozen.eventLabel().isBlank()
                || (frozen.debitAmount() != null && frozen.debitAmount().compareTo(debitAmount) != 0)
                || (frozen.creditAmount() != null && frozen.creditAmount().compareTo(creditAmount) != 0)
                || frozen.bankEventNumber() != null || frozen.accountingDate() != null
                || frozen.operationDate() != null) {
            throw new IllegalArgumentException("Banking context conflicts with frozen v2 request");
        }
        validateAccount(snapshot.debtorAccountReference());
        validateAccount(snapshot.creditorAccountReference());
        if (!snapshot.debtorAccountReference().split("-", -1)[0].equals(frozen.originBranch())) {
            throw new IllegalArgumentException("Frozen origin agency differs from debtor agency");
        }
        var reference = snapshot.publicPaymentReference().value();
        var providerEvent = new AmplitudePaymentProviderEvent(
                reference, frozen.operationCode(), bankCurrency, context.nature(), frozen.technicalUser(),
                snapshot.debtorAccountReference(), snapshot.creditorAccountReference(),
                debitAmount, creditAmount, frozen.eventLabel());
        providerEvent.setAgsa(frozen.originBranch());
        // Do not populate native commission/tax aliases or bank-owned outcome fields.
        return new AmplitudePaymentEventRequest(reference, snapshot.snapshotVersion(),
                providerEvent, context.requestedAt());
    }

    private static void validateAccount(String account) {
        if (account == null || !account.matches("[^-]+-[^-]+-[^-]+")) {
            throw new IllegalArgumentException("Account must use age-ncp-clc format");
        }
    }
}
