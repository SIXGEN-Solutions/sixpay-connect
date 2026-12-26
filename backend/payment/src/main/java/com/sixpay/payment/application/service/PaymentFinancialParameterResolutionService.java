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

        List<Allocation> allocations = new ArrayList<>();
        allocations.add(allocation(scope, Flow.PRINCIPAL, principal, debtor, treasury));
        if (commission.signum() > 0) {
            allocations.add(allocation(scope, Flow.COMMISSION, new Money(commission, principal.currency()),
                    debtor, account(scope + ".COMMISSION_ACCOUNT")));
        }
        if (tax.signum() > 0) {
            allocations.add(allocation(scope, Flow.TAX, new Money(tax, principal.currency()),
                    debtor, account(scope + ".TAX_ACCOUNT")));
        }

        var result = new PaymentFinancialParameters(institution, operationCode, debtor, principal,
                mode, value, rate, allocations);
        // Confirm unique accounts only after the entire configuration has been validated.
        var references = new LinkedHashSet<FinancialAccountReference>();
        references.add(debtor);
        for (Allocation allocation : result.allocations()) {
            references.add(allocation.destination());
            allocation.liaison().ifPresent(pair -> {
                references.add(pair.sourceCredit());
                references.add(pair.destinationDebit());
            });
        }
        accounts.verify(institution, principal.currency(), List.copyOf(references), correlationId);
        return result;
    }

    private Allocation allocation(String scope, Flow flow, Money amount,
                                  FinancialAccountReference debtor, FinancialAccountReference destination) {
        Optional<LiaisonPair> liaison = Optional.empty();
        if (!debtor.branch().equals(destination.branch())) {
            String flowCode = switch (flow) {
                case PRINCIPAL -> "P";
                case COMMISSION -> "C";
                case TAX -> "T";
            };
            String prefix = scope + ".L." + flowCode + ".";
            liaison = Optional.of(new LiaisonPair(
                    account(prefix + debtor.branch() + ".S"),
                    account(prefix + destination.branch() + ".D")));
        }
        return new Allocation(flow, amount, destination, liaison);
    }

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
