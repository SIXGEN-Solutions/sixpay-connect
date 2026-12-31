package com.sixpay.tests.assembled;

import com.sixpay.SixpayApplication;
import com.sixpay.accounting.application.port.output.AccountingCandidateProjectionRepository;
import com.sixpay.payment.application.event.PaymentT0AccountingFact;
import com.sixpay.payment.application.port.output.PaymentAccountingProjectionPort;
import com.sixpay.payment.application.service.PaymentFinancialSnapshotGenerationService;
import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.payment.domain.model.PaymentId;
import com.sixpay.payment.domain.model.PublicPaymentReference;
import com.sixpay.payment.domain.model.financial.FinancialAccountReference;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters;
import com.sixpay.sharedkernel.domain.valueobject.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import com.sixpay.tests.support.CrossModulePostgreSqlTestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ACCOUNTING_T1 closure topology gate.
 *
 * <p>Functional TFJ invariants are exercised in the owning Accounting and
 * Payment modules. This assembled test proves that the provider-neutral
 * internal transport, Accounting TFJ ingestion/finality publication and the
 * Payment TFJ listener participate in the same modular-monolith runtime.</p>
 */
@SpringBootTest(
        classes = SixpayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "sixpay.messaging.outbox.enabled=true"
)
@ActiveProfiles("assembled-test")
@EnabledIfSystemProperty(
        named = "sixpay.assembled.tests",
        matches = "true"
)
class AccountingT1TfjClosureIT
        extends CrossModulePostgreSqlTestSupport {

    @Autowired
    private ApplicationContext context;

    @Autowired PaymentAccountingProjectionPort financialProjection;
    @Autowired AccountingCandidateProjectionRepository candidates;

    @Test
    void frozenInterAgencyLedgerReachesAccountingUnchangedAndReplayIsIdempotent() {
        var debtor = FinancialAccountReference.parse("00001-000111-01");
        var treasury = FinancialAccountReference.parse("00002-000222-01");
        var commission = FinancialAccountReference.parse("00003-000333-01");
        var tax = FinancialAccountReference.parse("00004-000444-01");
        var institution = FinancialInstitutionCode.of("LRB");
        var principal = Money.of(new BigDecimal("1000"), "XAF");
        var now = Instant.parse("2026-12-26T14:00:00Z");
        var paymentId = new PaymentId(UUID.randomUUID());
        var paymentReference = PublicPaymentReference.of("PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV");
        var params = new PaymentFinancialParameters(institution, "001", debtor, principal,
                PaymentFinancialParameters.CommissionMode.FIXED, new BigDecimal("100"),
                new BigDecimal("20"), List.of(
                allocation(PaymentFinancialParameters.Flow.PRINCIPAL, principal, treasury),
                allocation(PaymentFinancialParameters.Flow.COMMISSION, Money.of(new BigDecimal("100"), "XAF"), commission),
                allocation(PaymentFinancialParameters.Flow.TAX, Money.of(new BigDecimal("20"), "XAF"), tax)));
        var snapshot = new PaymentFinancialSnapshotGenerationService(UUID::randomUUID).generate(
                new PaymentFinancialSnapshotGenerationService.PaymentFacts(paymentId, paymentReference,
                        institution, "001", principal, debtor, treasury), params, "TECH", now).snapshot();
        var fact = new PaymentT0AccountingFact(UUID.randomUUID(), now.plusSeconds(1), 1, paymentId.value(),
                paymentReference.value(), "FES5_IT", institution.value(), "POSTED_PENDING_TFJ", "COMPLETED",
                "001/000001", now.plusSeconds(1), LocalDate.of(2026, 12, 26), snapshot.snapshotId(), snapshot.snapshotVersion(),
                snapshot.finalizedAt().orElseThrow(), snapshot.debtorAccountReference(), snapshot.creditorAccountReference(),
                principal.amount(), "XAF", now.plusSeconds(1),
                snapshot.entries().stream().map(e -> new PaymentT0AccountingFact.Entry(e.entrySnapshotId(), e.sequence(),
                        e.direction().name(), e.accountReference(), e.amount().amount(),
                        e.amount().currency().getCurrencyCode(), e.createdAt())).toList());
        assertThat(financialProjection.available()).isTrue();
        financialProjection.project(fact);
        var first = candidates.findByBusinessIdentity(paymentId.value(), snapshot.snapshotId()).orElseThrow();
        financialProjection.project(fact);
        var replay = candidates.findByBusinessIdentity(paymentId.value(), snapshot.snapshotId()).orElseThrow();
        assertThat(replay.id()).isEqualTo(first.id());
        assertThat(replay.entries()).hasSize(snapshot.entries().size());
        for (int i = 0; i < snapshot.entries().size(); i++) {
            var expected = snapshot.entries().get(i);
            var actual = replay.entries().get(i);
            assertThat(actual.entrySnapshotId()).isEqualTo(expected.entrySnapshotId());
            assertThat(actual.sequence()).isEqualTo(expected.sequence());
            assertThat(actual.accountReference()).isEqualTo(expected.accountReference());
            assertThat(actual.direction()).isEqualTo(expected.direction().name());
            assertThat(actual.amount()).isEqualByComparingTo(expected.amount().amount());
            assertThat(actual.currency()).isEqualTo(expected.amount().currency());
        }
    }

    private static PaymentFinancialParameters.Allocation allocation(
            PaymentFinancialParameters.Flow flow, Money amount, FinancialAccountReference destination) {
        return new PaymentFinancialParameters.Allocation(flow, amount, destination,
                Optional.of(new PaymentFinancialParameters.LiaisonPair(
                        FinancialAccountReference.parse("00001-000999-01"),
                        FinancialAccountReference.parse(destination.branch() + "-000999-01"))));
    }

    @Test
    void accountingTfjAndPaymentFinalityAreAssembledThroughInternalTransport() {
        assertBeanPresent(
                "com.sixpay.common.messaging.transport.IntegrationEventTransport"
        );
        assertBeanPresent(
                "com.sixpay.accounting.application.service.TfjIngestionService"
        );
        assertBeanPresent(
                "com.sixpay.accounting.application.service.TfjFinalityPublicationService"
        );
        assertBeanPresent(
                "com.sixpay.payment.infrastructure.messaging.internal."
                        + "PaymentTfjFinalityIntegrationEventListener"
        );
    }

    private void assertBeanPresent(String typeName) {
        Class<?> type = requiredType(typeName);
        assertThat(context.getBeansOfType(type))
                .as(typeName + " must participate in the assembled T1 runtime")
                .isNotEmpty();
    }

    private static Class<?> requiredType(String typeName) {
        try {
            return Class.forName(typeName);
        } catch (ClassNotFoundException exception) {
            throw new AssertionError(
                    "Required ACCOUNTING_T1 type is absent: " + typeName,
                    exception
            );
        }
    }
}
