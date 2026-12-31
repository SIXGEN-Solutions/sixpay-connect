package com.sixpay.payment.application.service;

import com.sixpay.common.identifier.IdentifierGenerator;
import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.payment.domain.model.PaymentId;
import com.sixpay.payment.domain.model.PublicPaymentReference;
import com.sixpay.payment.domain.model.financial.BankingEntryDetails;
import com.sixpay.payment.domain.model.financial.BankingEventDetails;
import com.sixpay.payment.domain.model.financial.FinancialAccountReference;
import com.sixpay.payment.domain.model.financial.FinancialEntryDirection;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEntrySnapshot;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEventSnapshot;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.CommissionMode;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.Flow;
import com.sixpay.sharedkernel.domain.valueobject.Money;

import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;

/** Build the internal v2 snapshot from resolved facts, without I/O or lifecycle activation. */
public final class PaymentFinancialSnapshotGenerationService {
    private final IdentifierGenerator<UUID> identifiers;

    public PaymentFinancialSnapshotGenerationService(IdentifierGenerator<UUID> identifiers) {
        this.identifiers = Objects.requireNonNull(identifiers);
    }

    /**
     * Caller must obtain these facts from the same Payment and confirmed CUT configuration.
     * This in-memory capability is not an authorization, a persistence operation or a bank command.
     */
    public GeneratedSnapshot generate(PaymentFacts payment, PaymentFinancialParameters parameters,
                                      String technicalUser, Instant createdAt) {
        Objects.requireNonNull(payment);
        Objects.requireNonNull(parameters);
        Objects.requireNonNull(createdAt);
        if (technicalUser == null || technicalUser.isBlank()) {
            throw new IllegalArgumentException("Missing frozen technical user");
        }
        if (!payment.institution().equals(parameters.institution())
                || !payment.operationCode().equals(parameters.operationCode())
                || !payment.principal().equals(parameters.principal())
                || !payment.debtor().equals(parameters.debtor())
                || !payment.treasury().equals(parameters.allocations().getFirst().destination())) {
            throw new IllegalArgumentException("Financial parameters do not match Payment facts");
        }
        if ((parameters.commissionMode() == CommissionMode.NONE
                && (!parameters.commission().isZero() || !parameters.tax().isZero()))
                || (!parameters.tax().isZero() && parameters.commission().isZero())) {
            throw new IllegalArgumentException("Inconsistent resolved fee allocations");
        }
        int scale = payment.principal().currency().getDefaultFractionDigits();
        for (var allocation : parameters.allocations()) {
            if (scale < 0 || allocation.amount().amount().scale() > scale) {
                throw new IllegalArgumentException("Invalid resolved monetary precision");
            }
        }
        String user = technicalUser.strip();
        String label = "PAIEMENT/" + payment.reference().value();
        // Do not derive provider nature, bank amount semantics or bank-assigned facts in FES-2.
        var event = PaymentFinancialEventSnapshot.draft(
                identifiers.generate(), payment.paymentId(), payment.reference(), payment.institution(),
                payment.debtor().canonical(), payment.treasury().canonical(), payment.principal(),
                PaymentFinancialEventSnapshot.MULTI_ENTRY_VERSION, createdAt,
                new BankingEventDetails(payment.operationCode(), null, user, null, null, label,
                        null, null, null, payment.debtor().branch()));

        append(event, 1, FinancialEntryDirection.DEBIT, payment.debtor(), parameters.total(),
                payment.operationCode(), user, label, createdAt);

        int sequence = 2;
        // Sort explicitly by business flow, not input list order or an account's lexical order.
        for (var allocation : parameters.allocations().stream()
                .sorted(Comparator.comparingInt(a -> order(a.flow()))).toList()) {
            if (allocation.liaison().isPresent()) {
                var liaison = allocation.liaison().orElseThrow();
                append(event, sequence++, FinancialEntryDirection.CREDIT, liaison.sourceCredit(),
                        allocation.amount(), payment.operationCode(), user, label, createdAt);
                append(event, sequence++, FinancialEntryDirection.DEBIT, liaison.destinationDebit(),
                        allocation.amount(), payment.operationCode(), user, label, createdAt);
            }
            append(event, sequence++, FinancialEntryDirection.CREDIT, allocation.destination(),
                    allocation.amount(), payment.operationCode(), user, label, createdAt);
        }
        event.finalizeAt(createdAt);
        return new GeneratedSnapshot(event, parameters);
    }

    private static int order(Flow flow) {
        return switch (flow) {
            case PRINCIPAL -> 0;
            case COMMISSION -> 1;
            case TAX -> 2;
        };
    }

    private void append(PaymentFinancialEventSnapshot event, int sequence, FinancialEntryDirection direction,
                        FinancialAccountReference account, Money amount, String operation, String user,
                        String label, Instant createdAt) {
        var details = new BankingEntryDetails(
                account.branch(), null, account.number(), null, account.key(), operation,
                Integer.toString(sequence), user, null, null, null, label, null, null,
                null, null, null, null, null, null);
        event.addEntry(new PaymentFinancialEntrySnapshot(
                identifiers.generate(), sequence, direction, account.canonical(), amount, createdAt, details));
    }

    public record PaymentFacts(PaymentId paymentId, PublicPaymentReference reference,
                               FinancialInstitutionCode institution, String operationCode,
                               Money principal, FinancialAccountReference debtor,
                               FinancialAccountReference treasury) {
        public PaymentFacts {
            Objects.requireNonNull(paymentId);
            Objects.requireNonNull(reference);
            Objects.requireNonNull(institution);
            Objects.requireNonNull(principal);
            Objects.requireNonNull(debtor);
            Objects.requireNonNull(treasury);
            if (operationCode == null || !operationCode.matches("[A-Z0-9]{1,3}")
                    || !principal.isPositive() || debtor.equals(treasury)) {
                throw new IllegalArgumentException("Invalid Payment facts");
            }
        }
    }

    /** Retains tariff provenance in memory; no durable v2 persistence is enabled in this lot. */
    public static final class GeneratedSnapshot {
        private final PaymentFinancialEventSnapshot snapshot;
        private final PaymentFinancialParameters parameters;

        private GeneratedSnapshot(PaymentFinancialEventSnapshot snapshot, PaymentFinancialParameters parameters) {
            this.snapshot = snapshot;
            this.parameters = parameters;
        }

        public PaymentFinancialEventSnapshot snapshot() {
            return snapshot;
        }

        public PaymentFinancialParameters parameters() {
            return parameters;
        }
    }
}
