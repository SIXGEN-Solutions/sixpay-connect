package com.sixpay.payment.application.service;

import com.sixpay.payment.application.port.output.PaymentAccountingProjectionPort;
import com.sixpay.common.identifier.IdentifierGenerator;
import com.sixpay.common.context.CorrelationId;
import com.sixpay.common.time.TimeProvider;
import com.sixpay.payment.application.port.output.PaymentLookupPort;
import com.sixpay.payment.application.port.output.PaymentTreasuryAccountResolutionPort;
import com.sixpay.payment.application.port.output.banking.PaymentFinancialAccountVerificationPort;
import com.sixpay.payment.application.port.output.configuration.PaymentConfigurationParameterPort;
import com.sixpay.payment.domain.model.*;
import com.sixpay.payment.domain.model.financial.*;
import com.sixpay.payment.domain.repository.PaymentFinancialSnapshotRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Resolve once, outside the short atomic financial-freeze transaction. */
@Service
public final class PaymentFinancialPreparationService {
    private final PaymentLookupPort lookup;
    private final PaymentFinancialSnapshotRepository snapshots;
    private final ObjectProvider<PaymentTreasuryAccountResolutionPort> treasury;
    private final ObjectProvider<PaymentFinancialAccountVerificationPort> accounts;
    private final ObjectProvider<PaymentConfigurationParameterPort> parameters;
    private final IdentifierGenerator<UUID> identifiers;
    private final PaymentFinancialFreezeService freeze;
    private final TimeProvider clock;
    private final ObjectProvider<PaymentAccountingProjectionPort> accounting;

    public PaymentFinancialPreparationService(PaymentLookupPort lookup,
            PaymentFinancialSnapshotRepository snapshots, ObjectProvider<PaymentTreasuryAccountResolutionPort> treasury,
            ObjectProvider<PaymentFinancialAccountVerificationPort> accounts,
            ObjectProvider<PaymentConfigurationParameterPort> parameters, IdentifierGenerator<UUID> identifiers,
            PaymentFinancialFreezeService freeze, TimeProvider clock, ObjectProvider<PaymentAccountingProjectionPort> accounting) {
        this.lookup = lookup; this.snapshots = snapshots; this.treasury = treasury;
        this.accounts = accounts; this.parameters = parameters; this.identifiers = identifiers;
        this.freeze = freeze; this.clock = clock; this.accounting = accounting;
    }

    public Payment prepare(Payment payment, CorrelationId correlation, Instant deadline) {
        var state = payment.toState();
        if (!state.multiEntrySelected()) return payment;
        if (state.financialAuthorization().isPresent()) return requireFrozen(payment);
        if (payment.status() != PaymentStatus.PENDING_CONFIRMATION || state.confirmationChallenge().isPresent()) {
            throw new IllegalStateException("Financial preparation must precede OTP");
        }
        if (!clock.now().isBefore(deadline)) throw new IllegalStateException("Financial preparation deadline exceeded");
        if (!Objects.requireNonNull(accounting.getIfAvailable(), "Local accounting projection delivery unavailable").available()) {
            throw new IllegalStateException("Local accounting projection delivery unavailable");
        }
        var parameterPort = Objects.requireNonNull(parameters.getIfAvailable(), "Financial parameter bridge");
        var treasuryPort = Objects.requireNonNull(treasury.getIfAvailable(), "Treasury bridge");
        var accountPort = Objects.requireNonNull(accounts.getIfAvailable(), "Financial account verification bridge");
        var institution = state.financialInstitutionCode();
        var currency = state.requestedAmount().currency();
        String bankDev = parameterPort.requireValue("FIN." + institution.value() + "." + currency.getCurrencyCode() + ".BANK_DEV");
        if (!"XAF".equals(currency.getCurrencyCode()) || !"001".equals(bankDev)) {
            throw new IllegalStateException("Bank currency mapping is not qualified for v2 T0");
        }
        var mapping = new PaymentEventContextService(parameterPort).resolve(clock.now());
        var cut = treasuryPort.resolve(payment, clock.now());
        var debtor = FinancialAccountReference.parse(state.debtorAccountReference().integrationAccountToken());
        var target = FinancialAccountReference.parse(cut.accountToken());
        var resolved = new PaymentFinancialParameterResolutionService(parameterPort, accountPort)
                .resolve(institution, mapping.operationCode(), state.requestedAmount(), debtor, target, correlation);
        Instant at = clock.now();
        if (!at.isBefore(deadline)) throw new IllegalStateException("Financial preparation deadline exceeded");
        var generated = new PaymentFinancialSnapshotGenerationService(identifiers).generate(
                new PaymentFinancialSnapshotGenerationService.PaymentFacts(payment.id(), payment.publicPaymentReference(),
                        institution, mapping.operationCode(), state.requestedAmount(), debtor, target),
                resolved, mapping.technicalUser(), at);
        var authorization = FinancialAuthorizationContext.from(generated.snapshot(), resolved, cut, bankDev);
        freeze.freeze(payment.id(), generated.snapshot(), authorization, at);
        return requireFrozen(lookup.findById(payment.id()).orElseThrow(() -> new PaymentNotFoundException(payment.id())));
    }

    public Payment requireFrozen(Payment payment) {
        if (!payment.toState().multiEntrySelected()) return payment;
        var state = payment.toState();
        state.financialAuthorization().orElseThrow(() -> new IllegalStateException("Financial authorization not frozen"))
                .requirePayment(state, snapshots.findByPaymentId(payment.id()).orElseThrow());
        return payment;
    }
}
