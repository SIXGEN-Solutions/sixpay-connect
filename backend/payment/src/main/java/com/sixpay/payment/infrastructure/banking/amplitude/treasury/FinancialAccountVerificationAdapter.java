package com.sixpay.payment.infrastructure.banking.amplitude.treasury;

import com.sixpay.common.context.CorrelationId;
import com.sixpay.payment.application.port.output.banking.PaymentFinancialAccountVerificationPort;
import com.sixpay.payment.application.port.output.configuration.PaymentConfigurationParameterPort;
import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.payment.domain.model.financial.FinancialAccountReference;

import java.util.Currency;
import java.util.List;
import java.util.Objects;

/** Reuses the existing Regional read-only lookup, without changing the Treasury adapter. */
public final class FinancialAccountVerificationAdapter implements PaymentFinancialAccountVerificationPort {
    private final FinancialInstitutionCode routedInstitution;
    private final TreasuryAccountLookupClient client;
    private final PaymentConfigurationParameterPort parameters;

    public FinancialAccountVerificationAdapter(FinancialInstitutionCode routedInstitution,
                                               TreasuryAccountLookupClient client,
                                               PaymentConfigurationParameterPort parameters) {
        this.routedInstitution = Objects.requireNonNull(routedInstitution);
        this.client = Objects.requireNonNull(client);
        this.parameters = Objects.requireNonNull(parameters);
    }

    @Override
    public void verify(FinancialInstitutionCode institution, Currency currency,
                       List<FinancialAccountReference> accounts, CorrelationId correlationId) {
        var references = List.copyOf(accounts);
        if (references.isEmpty()) {
            throw new IllegalStateException("Empty financial bank account set");
        }
        String dev = bankDev(institution, currency, correlationId);
        for (var account : references) {
            if (!account.equals(lookupConfirmed(account.branch(), account.number(), dev, correlationId))) {
                throw new IllegalStateException("Financial bank account identity or currency mismatch");
            }
        }
    }

    @Override
    public FinancialAccountReference resolve(FinancialInstitutionCode institution, Currency currency,
                                             String branch, String accountNumber, CorrelationId correlationId) {
        if (branch == null || !branch.matches("[0-9]+")
                || accountNumber == null || !accountNumber.matches("[0-9]+")
                || branch.length() + accountNumber.length() + 3 > 256) {
            throw new IllegalArgumentException("Invalid financial bank account lookup identity");
        }
        return lookupConfirmed(branch, accountNumber, bankDev(institution, currency, correlationId), correlationId);
    }

    private String bankDev(FinancialInstitutionCode institution, Currency currency, CorrelationId correlationId) {
        Objects.requireNonNull(institution);
        Objects.requireNonNull(currency);
        Objects.requireNonNull(correlationId);
        if (!routedInstitution.equals(institution)) {
            throw new IllegalStateException("Financial bank lookup route mismatch");
        }
        String key = "FIN." + institution.value() + "." + currency.getCurrencyCode() + ".BANK_DEV";
        String dev = parameters.requireValue(key);
        if (dev == null || !dev.matches("[A-Z0-9]{1,3}")) {
            throw new IllegalStateException("Missing or invalid bank currency mapping");
        }
        return dev;
    }

    private FinancialAccountReference lookupConfirmed(String branch, String number, String dev,
                                                       CorrelationId correlationId) {
        var response = client.lookup(branch, number, correlationId);
        if (response == null || !"SUCCESS".equals(response.code()) || response.data() == null) {
            throw new IllegalStateException("Financial bank account not confirmed");
        }
        var data = response.data();
        if (!branch.equals(data.age()) || !number.equals(data.ncp()) || !dev.equals(data.dev())) {
            throw new IllegalStateException("Financial bank account identity or currency mismatch");
        }
        try {
            return new FinancialAccountReference(data.age(), data.ncp(), data.clc());
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Invalid financial bank account identity");
        }
    }
}
