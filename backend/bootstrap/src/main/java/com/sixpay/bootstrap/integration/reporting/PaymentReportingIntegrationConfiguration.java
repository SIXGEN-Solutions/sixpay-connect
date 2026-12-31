package com.sixpay.bootstrap.integration.reporting;

import com.sixpay.integration.messaging.properties.OutboxRelayProperties;
import com.sixpay.payment.application.port.output.PaymentAuditProjectionPort;
import com.sixpay.payment.infrastructure.outbox.PaymentOutboxCompletionService;
import com.sixpay.payment.infrastructure.outbox.claim.PaymentOutboxClaimService;
import com.sixpay.payment.infrastructure.reporting.PaymentAuditOutboxRelay;
import com.sixpay.reporting.application.port.input.ProjectPaymentAuditUseCase;
import com.sixpay.reporting.application.query.PaymentAuditFact;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.UUID;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "sixpay.messaging.outbox", name = "enabled",
        havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(OutboxRelayProperties.class)
@EnableScheduling
public class PaymentReportingIntegrationConfiguration {
    @Bean
    PaymentAuditProjectionPort paymentAuditProjectionPort(ProjectPaymentAuditUseCase reporting) {
        return fact -> {
            UUID correlation;
            try {
                correlation = UUID.fromString(fact.correlationId());
                if (!correlation.toString().equalsIgnoreCase(fact.correlationId())) {
                    throw new IllegalArgumentException("Invalid correlation");
                }
            } catch (IllegalArgumentException failure) {
                throw new IllegalArgumentException("Audit correlation must be a UUID");
            }
            reporting.project(new PaymentAuditFact(fact.evidenceId(), fact.paymentId(),
                    fact.paymentReference(), fact.eventType(), fact.paymentStatus(),
                    fact.aggregateVersion(), fact.eventSequence(), correlation,
                    fact.occurredAt(), fact.financialInstitutionCode()));
        };
    }

    @Bean
    PaymentAuditOutboxRelay paymentAuditOutboxRelay(PaymentOutboxClaimService claims,
            PaymentOutboxCompletionService completion, PaymentAuditProjectionPort projection,
            ObjectMapper json, OutboxRelayProperties properties) {
        return new PaymentAuditOutboxRelay(claims, completion, projection, json, Clock.systemUTC(),
                properties.batchSize(), properties.maxAttempts(),
                properties.processingTimeout(), properties.retryDelay());
    }
}
