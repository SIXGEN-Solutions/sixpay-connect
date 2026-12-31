package com.sixpay.bootstrap.integration.accounting;

import com.sixpay.accounting.application.service.AccountingCandidateProjectionService;
import com.sixpay.accounting.events.PaymentT0FinalizedForAccounting;
import com.sixpay.integration.messaging.properties.OutboxRelayProperties;
import com.sixpay.payment.application.port.output.PaymentAccountingProjectionPort;
import com.sixpay.payment.infrastructure.accounting.relay.PaymentAccountingOutboxRelay;
import com.sixpay.payment.infrastructure.outbox.PaymentOutboxCompletionService;
import com.sixpay.payment.infrastructure.outbox.claim.PaymentOutboxClaimService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.Currency;

/** Composition only: translate the approved internal contract, keep ownership in each domain. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "sixpay.messaging.outbox", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(OutboxRelayProperties.class)
@EnableScheduling
public class PaymentAccountingIntegrationConfiguration {
    @Bean
    PaymentAccountingProjectionPort paymentAccountingProjectionPort(
            ObjectProvider<AccountingCandidateProjectionService> accounting) {
        return new PaymentAccountingProjectionPort() {
            @Override public boolean available() { return accounting.getIfAvailable() != null; }
            @Override public void project(com.sixpay.payment.application.event.PaymentT0AccountingFact fact) {
                accounting.getObject().project(new PaymentT0FinalizedForAccounting(
                fact.eventId(), fact.occurredAt(), fact.schemaVersion(), fact.paymentId(),
                fact.publicPaymentReference(), fact.partnerId(), fact.financialInstitutionCode(),
                fact.paymentStatus(), fact.t0Outcome(), fact.bankReference(), fact.t0ObservedAt(),
                fact.accountingBusinessDate(), fact.financialSnapshotId(), fact.financialSnapshotVersion(),
                fact.financialSnapshotFinalizedAt(), fact.debtorAccountReference(), fact.creditorAccountReference(),
                fact.amount(), Currency.getInstance(fact.currency()), fact.paymentOccurredAt(),
                fact.entries().stream().map(e -> new PaymentT0FinalizedForAccounting.Entry(e.entrySnapshotId(),
                        e.sequence(), e.direction(), e.accountReference(), e.amount(), Currency.getInstance(e.currency()),
                        e.createdAt())).toList()));
            }
        };
    }

    @Bean
    PaymentAccountingOutboxRelay paymentAccountingOutboxRelay(PaymentOutboxClaimService claims,
            PaymentOutboxCompletionService completion, PaymentAccountingProjectionPort projection,
            ObjectMapper json, OutboxRelayProperties properties) {
        return new PaymentAccountingOutboxRelay(claims, completion, projection, json, Clock.systemUTC(),
                properties.batchSize(), properties.maxAttempts(), properties.processingTimeout(), properties.retryDelay());
    }
}
