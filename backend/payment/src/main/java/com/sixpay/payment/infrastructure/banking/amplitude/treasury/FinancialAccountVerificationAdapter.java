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
        Objects.requireNonNull(institution);
        Objects.requireNonNull(currency);
        var references = List.copyOf(accounts);
        if (!routedInstitution.equals(institution) || references.isEmpty()) {
            throw new IllegalStateException("Financial bank lookup route mismatch or empty account set");
        }
        Objects.requireNonNull(correlationId);
        // The existing XAF deployment convention is 001. Other bank DEV codes are explicit.
        String key = "FIN." + institution.value() + "." + currency.getCurrencyCode() + ".BANK_DEV";
        String dev = parameters.requireValue(key);
        if (dev == null || !dev.matches("[A-Z0-9]{1,3}")) {
            throw new IllegalStateException("Missing or invalid bank currency mapping");
        }
        for (var account : references) {
            verifyAccount(account, dev, correlationId);
        }
    }

    private void verifyAccount(FinancialAccountReference account, String dev, CorrelationId correlationId) {
        TreasuryAccountLookupResponse response = client.lookup(account.branch(), account.number(), correlationId);
        if (response == null || !"SUCCESS".equals(response.code()) || response.data() == null) {
            throw new IllegalStateException("Financial bank account not confirmed");
        }
        var data = response.data();
        if (!account.branch().equals(data.age()) || !account.number().equals(data.ncp())
                || !account.key().equals(data.clc()) || !dev.equals(data.dev())) {
            throw new IllegalStateException("Financial bank account identity or currency mismatch");
        }
    }
}
