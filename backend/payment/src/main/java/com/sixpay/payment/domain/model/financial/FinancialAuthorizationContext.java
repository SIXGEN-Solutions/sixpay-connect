package com.sixpay.payment.domain.model.financial;

import com.sixpay.payment.domain.model.*;
import com.sixpay.payment.domain.model.evidence.EvidenceFingerprint;
import com.sixpay.sharedkernel.domain.valueobject.Money;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/** Durable authorization of exactly one frozen v2 financial request. */
public record FinancialAuthorizationContext(
        UUID snapshotId, EvidenceFingerprint fingerprint,
        Money principal, Money commission, Money tax, Money total,
        PaymentFinancialParameters.CommissionMode commissionMode,
        BigDecimal commissionValue, BigDecimal taxRate,
        TreasuryAccountReference treasury, String operationCode,
        String technicalUser, String bankCurrency
) {
    public FinancialAuthorizationContext {
        Objects.requireNonNull(snapshotId);
        Objects.requireNonNull(fingerprint);
        Objects.requireNonNull(principal);
        Objects.requireNonNull(commission);
        Objects.requireNonNull(tax);
        Objects.requireNonNull(total);
        Objects.requireNonNull(commissionMode);
        Objects.requireNonNull(commissionValue);
        Objects.requireNonNull(taxRate);
        Objects.requireNonNull(treasury);
        if (!principal.isPositive() || commission.amount().signum() < 0 || tax.amount().signum() < 0
                || !principal.add(commission).add(tax).equals(total)
                || !"XAF".equals(principal.currency().getCurrencyCode()) || !"001".equals(bankCurrency)
                || operationCode == null || !operationCode.matches("[A-Z0-9]{1,3}")
                || technicalUser == null || technicalUser.isBlank()) {
            throw new IllegalArgumentException("Invalid frozen financial authorization");
        }
    }

    public static FinancialAuthorizationContext from(PaymentFinancialEventSnapshot snapshot,
            PaymentFinancialParameters resolved, TreasuryAccountReference treasury, String bankCurrency) {
        var result = new FinancialAuthorizationContext(snapshot.snapshotId(),
                FinancialSnapshotV2Fingerprint.from(snapshot), resolved.principal(),
                resolved.commission(), resolved.tax(), resolved.total(), resolved.commissionMode(),
                resolved.commissionValue(), resolved.taxRate(), treasury,
                snapshot.bankingDetails().operationCode(), snapshot.bankingDetails().technicalUser(), bankCurrency);
        result.requireSnapshot(snapshot);
        return result;
    }

    public void requireSnapshot(PaymentFinancialEventSnapshot snapshot) {
        if (!snapshotId.equals(snapshot.snapshotId())
                || !fingerprint.equals(FinancialSnapshotV2Fingerprint.from(snapshot))
                || !principal.equals(snapshot.requestedAmount())
                || !total.equals(snapshot.entries().getFirst().amount())
                || !treasury.accountToken().equals(snapshot.creditorAccountReference())
                || !treasury.financialInstitutionCode().equals(snapshot.financialInstitutionCode())
                || !operationCode.equals(snapshot.bankingDetails().operationCode())
                || !technicalUser.equals(snapshot.bankingDetails().technicalUser())) {
            throw new IllegalStateException("Frozen financial authorization conflicts with snapshot");
        }
    }

    public void requirePayment(PaymentState state, PaymentFinancialEventSnapshot snapshot) {
        requireSnapshot(snapshot);
        if (!state.paymentId().equals(snapshot.paymentId())
                || !state.publicPaymentReference().equals(snapshot.publicPaymentReference())
                || !state.financialInstitutionCode().equals(snapshot.financialInstitutionCode())
                || !state.requestedAmount().equals(principal)
                || !state.debtorAccountReference().integrationAccountToken().equals(snapshot.debtorAccountReference())) {
            throw new IllegalStateException("Financial authorization conflicts with Payment");
        }
    }

    @Override public String toString() { return "FinancialAuthorizationContext[protected]"; }
}
