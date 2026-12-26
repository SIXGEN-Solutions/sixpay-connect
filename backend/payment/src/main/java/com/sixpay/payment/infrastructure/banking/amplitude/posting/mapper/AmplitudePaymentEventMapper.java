package com.sixpay.payment.infrastructure.banking.amplitude.posting.mapper;

import com.sixpay.payment.domain.model.financial.FinancialEntryDirection;
import com.sixpay.payment.domain.model.financial.FinancialSnapshotStatus;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEntrySnapshot;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEventSnapshot;
import com.sixpay.payment.infrastructure.banking.amplitude.posting.dto.AmplitudePaymentEventRequest;
import com.sixpay.payment.infrastructure.banking.amplitude.posting.dto.AmplitudePaymentProviderEvent;

import java.util.List;
import java.util.Objects;

/** Owns the ONLY mapping from finalized SIXPAY financial snapshot to Regional T0 wire DTO. */
public final class AmplitudePaymentEventMapper {

    public AmplitudePaymentEventRequest toRequest(
            PaymentFinancialEventSnapshot snapshot,
            AmplitudePaymentEventMappingContext context
    ) {
        Objects.requireNonNull(snapshot, "Financial event snapshot");
        Objects.requireNonNull(context, "Banking mapping context");
        if (snapshot.status() != FinancialSnapshotStatus.FINALIZED) {
            throw new IllegalArgumentException("Finalized financial snapshot required");
        }
        if (PaymentFinancialEventSnapshot.MULTI_ENTRY_VERSION.equals(snapshot.snapshotVersion())) {
            throw new IllegalArgumentException("V2 requires the dedicated, not yet activated T0 mapping");
        }
        if (!"VIRPAY".equals(context.nature())) {
            throw new IllegalArgumentException("Unsupported banking nature");
        }
        String currency = snapshot.requestedAmount().currency().getCurrencyCode();
        // ISO currency is stored in SIXPAY; the provider-specific DEV convention
        // is still applied only at the wire boundary.

        List<PaymentFinancialEntrySnapshot> entries = snapshot.entries();
        if (entries.size() != 2) {
            throw new IllegalArgumentException("Exactly two financial snapshot entries required");
        }
        PaymentFinancialEntrySnapshot debit = requireOne(entries, FinancialEntryDirection.DEBIT);
        PaymentFinancialEntrySnapshot credit = requireOne(entries, FinancialEntryDirection.CREDIT);
        validateAccount(snapshot.debtorAccountReference());
        validateAccount(snapshot.creditorAccountReference());
        if (!snapshot.debtorAccountReference().equals(debit.accountReference())
                || !snapshot.creditorAccountReference().equals(credit.accountReference())
                || !snapshot.requestedAmount().equals(debit.amount())
                || !snapshot.requestedAmount().equals(credit.amount())) {
            throw new IllegalArgumentException("Financial snapshot accounts or amounts mismatch");
        }
        String paymentReference = snapshot.publicPaymentReference().value();
        var providerEvent = new AmplitudePaymentProviderEvent();
        providerEvent.setPaymentReference(paymentReference);
        var frozen = snapshot.bankingDetails();
        providerEvent.setOperationCode(frozen != null && frozen.operationCode() != null
                ? frozen.operationCode() : context.operationCode());
        // Bank DEV currency convention (001); SIXPAY financial snapshot remains ISO XAF.
        providerEvent.setCurrency("001");
        providerEvent.setNature(frozen != null && frozen.nature() != null
                ? frozen.nature() : context.nature());
        providerEvent.setTechnicalUser(frozen != null && frozen.technicalUser() != null
                ? frozen.technicalUser() : context.technicalUser());
        providerEvent.setDebtorAccountReference(snapshot.debtorAccountReference());
        providerEvent.setCreditorAccountReference(snapshot.creditorAccountReference());
        providerEvent.setDebitAmount(debit.amount().amount());
        providerEvent.setCreditAmount(credit.amount().amount());
        providerEvent.setLabel(frozen != null && frozen.eventLabel() != null
                ? frozen.eventLabel() : "PAIEMENT/" + paymentReference);
        if (frozen != null) {
            providerEvent.setEve(frozen.bankEventNumber());
            providerEvent.setDco(frozen.accountingDate());
            providerEvent.setDou(frozen.operationDate());
            providerEvent.setAgsa(frozen.originBranch());
        }
        return new AmplitudePaymentEventRequest(
                paymentReference, snapshot.snapshotVersion(), providerEvent, context.requestedAt());
    }

    /**
     * Pure FES-3 preparation; deliberately not invoked by the live adapter.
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

    private static PaymentFinancialEntrySnapshot requireOne(
            List<PaymentFinancialEntrySnapshot> entries,
            FinancialEntryDirection direction
    ) {
        List<PaymentFinancialEntrySnapshot> matches = entries.stream()
                .filter(entry -> entry.direction() == direction).toList();
        if (matches.size() != 1) {
            throw new IllegalArgumentException("Exactly one " + direction + " entry required");
        }
        return matches.getFirst();
    }

    private static void validateAccount(String account) {
        if (account == null || !account.matches("[^-]+-[^-]+-[^-]+")) {
            throw new IllegalArgumentException("Account must use age-ncp-clc format");
        }
    }
}
