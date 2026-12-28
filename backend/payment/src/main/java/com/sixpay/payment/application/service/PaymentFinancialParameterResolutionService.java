package com.sixpay.payment.application.service;

import com.sixpay.common.context.CorrelationId;
import com.sixpay.payment.application.port.output.banking.PaymentFinancialAccountVerificationPort;
import com.sixpay.payment.application.port.output.configuration.PaymentConfigurationParameterPort;
import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.payment.domain.model.financial.FinancialAccountReference;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.Allocation;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.CommissionMode;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.Flow;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.LiaisonPair;
import com.sixpay.sharedkernel.domain.valueobject.Money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Resolve one set of financial parameters before authorization; does not post or persist. */
public final class PaymentFinancialParameterResolutionService {
    private final PaymentConfigurationParameterPort parameters;
    private final PaymentFinancialAccountVerificationPort accounts;

    public PaymentFinancialParameterResolutionService(PaymentConfigurationParameterPort parameters,
                                                      PaymentFinancialAccountVerificationPort accounts) {
        this.parameters = Objects.requireNonNull(parameters);
        this.accounts = Objects.requireNonNull(accounts);
    }

    public PaymentFinancialParameters resolve(FinancialInstitutionCode institution, String operationCode,
                                               Money principal, FinancialAccountReference debtor,
                                               FinancialAccountReference treasury, CorrelationId correlationId) {
        Objects.requireNonNull(institution);
        Objects.requireNonNull(principal);
        Objects.requireNonNull(debtor);
        Objects.requireNonNull(treasury);
        Objects.requireNonNull(correlationId);
        if (operationCode == null || !operationCode.matches("[A-Z0-9]{1,3}")) {
            throw new IllegalArgumentException("Invalid financial operation code");
        }
        int scale = principal.currency().getDefaultFractionDigits();
        if (scale < 0 || !principal.isPositive() || principal.amount().scale() > scale) {
            throw new IllegalArgumentException("Invalid principal amount or currency precision");
        }
        String scope = "FIN." + institution.value() + "." + principal.currency().getCurrencyCode();
        String tariff = scope + ".OP." + operationCode;
        CommissionMode mode;
        try {
            mode = CommissionMode.valueOf(required(tariff + ".COMMISSION_MODE"));
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Invalid commission mode");
        }
        BigDecimal value = BigDecimal.ZERO;
        BigDecimal rate = BigDecimal.ZERO;
        BigDecimal commission = BigDecimal.ZERO;
        BigDecimal tax = BigDecimal.ZERO;
        if (mode != CommissionMode.NONE) {
            value = decimal(tariff + ".COMMISSION_VALUE");
            rate = decimal(tariff + ".TAX_RATE");
            if (value.signum() <= 0 || (mode == CommissionMode.PERCENT && value.compareTo(BigDecimal.valueOf(100)) > 0)
                    || rate.compareTo(BigDecimal.valueOf(100)) > 0) {
                throw new IllegalStateException("Invalid commission or tax rate");
            }
            commission = (mode == CommissionMode.FIXED ? value
                    : principal.amount().multiply(value).movePointLeft(2))
                    .setScale(scale, RoundingMode.HALF_UP);
            tax = commission.multiply(rate).movePointLeft(2).setScale(scale, RoundingMode.HALF_UP);
        }

        List<PlannedAllocation> planned = new ArrayList<>();
        planned.add(new PlannedAllocation(Flow.PRINCIPAL, principal, treasury));
        if (commission.signum() > 0) {
            planned.add(new PlannedAllocation(Flow.COMMISSION, new Money(commission, principal.currency()),
                    account(scope + ".COMMISSION_ACCOUNT")));
        }
        if (tax.signum() > 0) {
            planned.add(new PlannedAllocation(Flow.TAX, new Money(tax, principal.currency()),
                    account(scope + ".TAX_ACCOUNT")));
        }
        if (planned.stream().anyMatch(a -> debtor.equals(a.destination()))) {
            throw new IllegalArgumentException("Invalid financial allocation");
        }
        boolean interAgency = planned.stream()
                .anyMatch(a -> !debtor.branch().equals(a.destination().branch()));
        String liaisonNumber = interAgency ? required(scope + ".LIAISON_ACCOUNT") : null;
        if (interAgency && !liaisonNumber.matches("[0-9]+")) {
            throw new IllegalStateException("Invalid liaison account number parameter");
        }

        // One NCP for all flows; each involved agency supplies its own bank-confirmed CLC.
        // The cache belongs only to this resolution, never to another payment.
        var liaisonByBranch = new LinkedHashMap<String, FinancialAccountReference>();
        List<Allocation> allocations = new ArrayList<>();
        for (var flow : planned) {
            Optional<LiaisonPair> liaison = Optional.empty();
            if (!debtor.branch().equals(flow.destination().branch())) {
                var source = liaisonByBranch.computeIfAbsent(debtor.branch(),
                        branch -> resolveLiaison(institution, principal, branch, liaisonNumber, correlationId));
                var destination = liaisonByBranch.computeIfAbsent(flow.destination().branch(),
                        branch -> resolveLiaison(institution, principal, branch, liaisonNumber, correlationId));
                liaison = Optional.of(new LiaisonPair(source, destination));
            }
            allocations.add(new Allocation(flow.flow(), flow.amount(), flow.destination(), liaison));
        }

        var result = new PaymentFinancialParameters(institution, operationCode, debtor, principal,
                mode, value, rate, allocations);
        var references = new LinkedHashSet<FinancialAccountReference>();
        references.add(debtor);
        for (Allocation allocation : result.allocations()) {
            references.add(allocation.destination());
        }
        // Liaison references were already confirmed by the read-only lookup.
        references.removeAll(liaisonByBranch.values());
        if (!references.isEmpty()) {
            accounts.verify(institution, principal.currency(), List.copyOf(references), correlationId);
        }
        return result;
    }

    private FinancialAccountReference resolveLiaison(FinancialInstitutionCode institution, Money principal,
                                                       String branch, String number, CorrelationId correlationId) {
        var reference = accounts.resolve(institution, principal.currency(), branch, number, correlationId);
        if (reference == null || !branch.equals(reference.branch()) || !number.equals(reference.number())) {
            throw new IllegalStateException("Financial liaison account identity mismatch");
        }
        return reference;
    }

    private record PlannedAllocation(Flow flow, Money amount, FinancialAccountReference destination) {}

    private FinancialAccountReference account(String key) {
        return FinancialAccountReference.parse(required(key));
    }

    private BigDecimal decimal(String key) {
        String value = required(key);
        if (!value.matches("[0-9]+(?:\\.[0-9]+)?")) {
            throw new IllegalStateException("Invalid non-negative decimal parameter: " + key);
        }
        return new BigDecimal(value);
    }

    private String required(String key) {
        if (key.length() > 64) {
            throw new IllegalArgumentException("Financial parameter key exceeds 64 characters");
        }
        String value = parameters.requireValue(key);
        if (value == null || value.isBlank() || value.length() > 256) {
            throw new IllegalStateException("Missing or invalid financial parameter: " + key);
        }
        return value.strip();
    }
}
