package com.sixpay.tests.assembled;

import com.sixpay.SixpayApplication;
import com.sixpay.common.context.CorrelationId;
import com.sixpay.common.messaging.transport.IntegrationEventTransport;
import com.sixpay.payment.application.port.output.PaymentAtomicPersistencePort;
import com.sixpay.payment.domain.model.*;
import com.sixpay.payment.domain.model.evidence.EvidenceFingerprint;
import com.sixpay.payment.infrastructure.reporting.PaymentAuditOutboxRelay;
import com.sixpay.reporting.application.port.input.GetPaymentTimelineUseCase;
import com.sixpay.reporting.application.query.PaymentTimelineQuery;
import com.sixpay.sharedkernel.domain.valueobject.Money;
import com.sixpay.tests.support.CrossModulePostgreSqlTestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(classes = SixpayApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"sixpay.messaging.outbox.enabled=true", "sixpay.messaging.outbox.polling-delay=3600000"})
@ActiveProfiles("assembled-test")
@EnabledIfSystemProperty(named = "sixpay.assembled.tests", matches = "true")
class PaymentAuditProjectionAssembledIT extends CrossModulePostgreSqlTestSupport {

    // The generic financial event transport is not part of this qualification.
    @MockitoBean IntegrationEventTransport genericTransport;
    @Autowired PaymentAtomicPersistencePort persistence;
    @Autowired PaymentAuditOutboxRelay relay;
    @Autowired GetPaymentTimelineUseCase timeline;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;

    @Test
    void committedNativeEventBecomesQueryableAndRollbackDoesNotStageEvidence() {
        Instant at = Instant.now().minusSeconds(2);
        Payment payment = newPayment(at);
        var events = List.copyOf(payment.domainEvents());
        persistence.persist(payment, events, at);
        for (int i = 0; i <= events.size(); i++) relay.poll();
        UUID id = payment.id().value();
        var page = timeline.getTimeline(new PaymentTimelineQuery(id, null, null, null,
                null, 50, Instant.now().plusSeconds(1)));
        assertThat(page.items()).extracting(entry -> entry.timelineEntryId())
                .containsExactlyInAnyOrderElementsOf(events.stream().map(event -> event.eventId()).toList());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reporting_payment_audit_evidence WHERE payment_id = ?",
                Long.class, id)).isEqualTo((long) events.size());

        Payment rolledBack = newPayment(at);
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            persistence.persist(rolledBack, List.copyOf(rolledBack.domainEvents()), at);
            throw new IllegalStateException("intentional rollback");
        })).isInstanceOf(IllegalStateException.class);
        relay.poll();
        UUID rolledBackId = rolledBack.id().value();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_outbox_events WHERE aggregate_id = ?",
                Long.class, rolledBackId)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM reporting_payment_audit_evidence WHERE payment_id = ?",
                Long.class, rolledBackId)).isZero();
    }

    private static Payment newPayment(Instant at) {
        UUID id = UUID.randomUUID();
        var bank = FinancialInstitutionCode.of("REGIONAL");
        var amount = Money.of(new BigDecimal("1000"), "XAF");
        var intent = new NewPaymentIntent(PaymentSource.TRESOR_PAY,
                ExternalPaymentReference.of("AUD-" + id), ExternalSubscriptionReference.of("SUB-" + id),
                new PaymentRequestIdentity(IdempotencyKey.of("AUD-" + id), RequestFingerprint.of("b".repeat(64)),
                        CorrelationId.of(UUID.randomUUID().toString())),
                bank, new DebtorAccountReference(bank, "vault:debtor:0001", "****************1234",
                        "v1:" + "a".repeat(64)), amount,
                new TreasuryAllocationIntent(List.of(new TreasuryAllocation(TreasuryBeneficiaryReference.of("TAX_A"), amount)), amount),
                EvidenceFingerprint.of("v1:sha256:" + "c".repeat(64)),
                new PaymentInitiationContext("TRESOR_PAY", "TP_APP_001", "TEST CUSTOMER",
                        ClaimType.AVI, "NIU-TEST-001", at, CallbackEndpoint.of("https://tresorpay.example.test/callback")));
        return Payment.receive(new PaymentId(id),
                PublicPaymentReference.of("PAY-" + id.toString().replace("-", "").substring(0, 26).toUpperCase()), intent, at);
    }
}
