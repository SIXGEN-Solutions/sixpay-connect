package com.sixpay.payment.infrastructure.banking.amplitude.treasury;

import com.sixpay.common.context.CorrelationId;
import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.payment.domain.model.financial.FinancialAccountReference;
import com.sixpay.payment.application.port.output.banking.PaymentFinancialAccountVerificationPort;
import com.sixpay.payment.application.port.output.configuration.PaymentConfigurationParameterPort;
import org.springframework.beans.factory.ObjectProvider;
import com.sixpay.payment.application.port.output.PaymentTreasuryAccountResolutionPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.util.Currency;
import java.util.List;

/** Composes the Payment-owned Treasury adapter over the already-approved banking HTTP client. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TreasuryResolutionProperties.class)
@ConditionalOnProperty(prefix = "sixpay.payment.treasury", name = "enabled", havingValue = "true")
public class TreasuryResolutionConfiguration {

    @Bean
    TreasuryAccountLookupClient treasuryAccountLookupClient(
            @Qualifier("amplitudePaymentConfirmationRestClient") RestClient restClient
    ) {
        return new RestTreasuryAccountLookupClient(restClient);
    }

    @Bean
    PaymentTreasuryAccountResolutionPort paymentTreasuryAccountResolutionPort(
            TreasuryResolutionProperties properties,
            TreasuryAccountLookupClient client
    ) {
        return new ConfiguredTreasuryAccountResolutionAdapter(properties, client);
    }

    @Bean
    PaymentFinancialAccountVerificationPort paymentFinancialAccountVerificationPort(
            TreasuryAccountLookupClient client, ObjectProvider<PaymentConfigurationParameterPort> parameterProvider) {
        return new PaymentFinancialAccountVerificationPort() {
            @Override
            public void verify(FinancialInstitutionCode institution, Currency currency,
                               List<FinancialAccountReference> accounts, CorrelationId correlation) {
                qualifiedAdapter(institution, currency).verify(institution, currency, accounts, correlation);
            }

            @Override
            public FinancialAccountReference resolve(FinancialInstitutionCode institution, Currency currency,
                                                     String branch, String accountNumber, CorrelationId correlation) {
                return qualifiedAdapter(institution, currency)
                        .resolve(institution, currency, branch, accountNumber, correlation);
            }

            private FinancialAccountVerificationAdapter qualifiedAdapter(FinancialInstitutionCode institution,
                                                                         Currency currency) {
                String key = "FIN." + institution.value() + "." + currency.getCurrencyCode() + ".BANK_DEV";
                String dev = parameterProvider.getObject().requireValue(key);
                if (!"XAF".equals(currency.getCurrencyCode()) || !"001".equals(dev))
                    throw new IllegalStateException("Bank currency mapping is not qualified for v2 T0");
                return new FinancialAccountVerificationAdapter(institution, client, ignored -> dev);
            }
        };
    }
}
