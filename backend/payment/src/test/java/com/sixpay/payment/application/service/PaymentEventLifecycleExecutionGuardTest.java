package com.sixpay.payment.application.service;

import com.sixpay.common.context.CorrelationId;
import com.sixpay.payment.application.port.output.PaymentLookupPort;
import com.sixpay.payment.application.port.output.banking.BankingRequestContext;
import com.sixpay.payment.application.port.output.banking.PaymentEventExecutionPort;
import com.sixpay.payment.application.port.output.banking.PaymentEventRecoveryPort;
import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.payment.domain.model.DebtorAccountReference;
import com.sixpay.payment.domain.model.TreasuryAccountReference;
import com.sixpay.payment.domain.model.financial.FinancialAuthorizationContext;
import com.sixpay.payment.domain.model.financial.FinancialSnapshotV2Fingerprint;
import com.sixpay.payment.domain.model.financial.FinancialEntryDirection;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEntrySnapshot;
import com.sixpay.payment.domain.model.financial.BankingEventDetails;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters;
import com.sixpay.payment.domain.model.Payment;
import com.sixpay.payment.domain.model.PaymentId;
import com.sixpay.payment.domain.model.PaymentState;
import com.sixpay.payment.domain.model.PaymentStatus;
import com.sixpay.payment.domain.model.PublicPaymentReference;
import com.sixpay.payment.domain.model.evidence.EvidenceFingerprint;
import com.sixpay.payment.domain.model.evidence.PostingIdempotencyKey;
import com.sixpay.payment.domain.model.evidence.PostingInstructionId;
import com.sixpay.payment.domain.model.financial.FinancialSnapshotStatus;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEventSnapshot;
import com.sixpay.payment.domain.policy.PaymentPolicyBundle;
import com.sixpay.payment.domain.policy.PostingInstructionIdentity;
import com.sixpay.payment.domain.repository.PaymentFinancialSnapshotRepository;
import com.sixpay.sharedkernel.domain.valueobject.Money;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PaymentEventLifecycleExecutionGuardTest {

    @Mock
    private PaymentLookupPort paymentLookupPort;
    @Mock
    private PaymentFinancialSnapshotRepository snapshotRepository;
    @Mock
    private PaymentPostingPreparationService postingPreparationService;
    @Mock
    private PaymentT0PostingReservationService reservationService;
    @Mock
    private PaymentFinalizationService finalizationService;
    @Mock
    private PaymentEventContextService contextService;
    @Mock
    private PaymentEventExecutionPort executionPort;
    @Mock
    private PaymentEventRecoveryPort recoveryPort;
    @Mock
    private PaymentPolicyBundle policies;

    @Test
    void samePaymentSameInstructionSameSnapshotNeverExecutesTwice() {
        Fixture fixture = fixture();

        when(fixture.payment.status())
                .thenReturn(PaymentStatus.POSTING_PENDING);
        when(fixture.payment.id()).thenReturn(fixture.paymentId);
        when(fixture.payment.publicPaymentReference())
                .thenReturn(fixture.reference);
        when(fixture.payment.businessVersion()).thenReturn(2L);
        when(fixture.payment.toState()).thenReturn(fixture.state);

        when(fixture.state.postingInstruction())
                .thenReturn(Optional.of(fixture.instruction));

        PaymentWorkflowResult result = service().execute(
                fixture.paymentId,
                fixture.instruction,
                fixture.context,
                fixture.requestedAt,
                policies
        );

        assertThat(result.stateChanged()).isFalse();
        assertThat(result.status())
                .isEqualTo(PaymentStatus.POSTING_PENDING);

        verifyNoInteractions(
                postingPreparationService,
                contextService,
                executionPort,
                finalizationService,
                recoveryPort
        );
    }

    @Test
    void staleConcurrentAuthorizationLoserDoesNotResolveContextOrPost() {
        Fixture fixture = fixture();

        when(fixture.payment.status())
                .thenReturn(PaymentStatus.APPROVED_FOR_POSTING);

        when(fixture.payment.id()).thenReturn(fixture.paymentId);
        when(fixture.payment.publicPaymentReference()).thenReturn(fixture.reference);
        when(fixture.payment.businessVersion()).thenReturn(2L);


        when(reservationService.reserve(
                eq(fixture.paymentId),
                eq(fixture.instruction),
                eq(fixture.requestedAt),
                any(PaymentEventExecutionPort.PaymentEventMappingContext.class)
        )).thenThrow(
                new PaymentT0PostingReservationService.ReservationLostException()
        );

        PaymentWorkflowResult result = service().execute(
                fixture.paymentId,
                fixture.instruction,
                fixture.context,
                fixture.requestedAt,
                policies
        );

        assertThat(result.stateChanged()).isFalse();

        verifyNoInteractions(
                executionPort,
                finalizationService,
                recoveryPort
        );

        verifyNoInteractions(contextService);
    }

    @Test
    void missingFrozenAuthorizationNeverReservesPostingInstruction() {
        Fixture fixture = fixture();
        when(fixture.payment.status())
                .thenReturn(PaymentStatus.APPROVED_FOR_POSTING);
        when(fixture.state.financialAuthorization()).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().execute(
                fixture.paymentId, fixture.instruction,
                fixture.context, fixture.requestedAt, policies
        ))
                .isInstanceOf(java.util.NoSuchElementException.class);

        verifyNoInteractions(
                reservationService,
                postingPreparationService,
                executionPort,
                finalizationService,
                recoveryPort
        );
    }

    @Test
    void sameKeyDifferentFinancialRequestIsConflictBeforeAnyBankCall() {
        Fixture fixture = fixture();

        when(fixture.payment.status())
                .thenReturn(PaymentStatus.APPROVED_FOR_POSTING);

        PostingInstructionIdentity conflicting =
                new PostingInstructionIdentity(
                        fixture.instruction.instructionId(),
                        fixture.instruction.idempotencyKey(),
                        fixture.instruction.amount(),
                        fixture.instruction.accountBindingFingerprint(),
                        EvidenceFingerprint.of(
                                "v1:sha256:" + "f".repeat(64)
                        )
                );
        when(reservationService.reserve(
                eq(fixture.paymentId),
                eq(conflicting),
                eq(fixture.requestedAt),
                any(PaymentEventExecutionPort.PaymentEventMappingContext.class)
        )).thenThrow(
                new IllegalStateException(
                        "Posting instruction conflicts with frozen T0 financial snapshot"
                )
        );

        assertThatThrownBy(() ->
                service().execute(
                        fixture.paymentId,
                        conflicting,
                        fixture.context,
                        fixture.requestedAt,
                        policies
                )
        )
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("financial snapshot");

        verifyNoInteractions(
                postingPreparationService,
                executionPort,
                finalizationService,
                recoveryPort
        );
    }

    private PaymentEventLifecycleOrchestrationService service() {
        return new PaymentEventLifecycleOrchestrationService(
                paymentLookupPort,
                snapshotRepository,
                postingPreparationService,
                reservationService,
                finalizationService,
                contextService,
                executionPort,
                recoveryPort
        );
    }

    private Fixture fixture() {
        PaymentId paymentId = new PaymentId(UUID.randomUUID());
        PublicPaymentReference reference =
                PublicPaymentReference.of(
                        "PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV"
                );
        Money amount =
                Money.of(new BigDecimal("1000.00"), "XAF");
        Instant requestedAt =
                Instant.parse("2026-09-07T05:00:00Z");

        Payment payment = mock(Payment.class);
        PaymentState state = mock(PaymentState.class);
        String debtor = "00001-12345678901-42";
        String treasury = "00001-98765432109-17";
        var bank = FinancialInstitutionCode.of("LRB");
        var snapshot = PaymentFinancialEventSnapshot.draft(UUID.randomUUID(), paymentId, reference, bank,
                debtor, treasury, amount, "v2", requestedAt,
                new BankingEventDetails("123", "VIRPAY", "SIXPAY", amount.amount(), amount.amount(),
                        "PAIEMENT/" + reference.value(), null, null, null, "00001"));
        snapshot.addEntry(new PaymentFinancialEntrySnapshot(UUID.randomUUID(), 1,
                FinancialEntryDirection.DEBIT, debtor, amount, requestedAt));
        snapshot.addEntry(new PaymentFinancialEntrySnapshot(UUID.randomUUID(), 2,
                FinancialEntryDirection.CREDIT, treasury, amount, requestedAt));
        snapshot.finalizeAt(requestedAt);
        var fingerprint = FinancialSnapshotV2Fingerprint.from(snapshot);
        var authorization = new FinancialAuthorizationContext(snapshot.snapshotId(), fingerprint,
                amount, Money.zero(amount.currency()), Money.zero(amount.currency()), amount,
                PaymentFinancialParameters.CommissionMode.NONE, BigDecimal.ZERO, BigDecimal.ZERO,
                new TreasuryAccountReference(bank, "CUT-CONFIG", treasury, "****32109", "v1"),
                "123", "SIXPAY", "001");
        org.mockito.Mockito.lenient().when(paymentLookupPort.findById(paymentId))
                .thenReturn(Optional.of(payment));
        org.mockito.Mockito.lenient().when(snapshotRepository.findByPaymentId(paymentId))
                .thenReturn(Optional.of(snapshot));
        org.mockito.Mockito.lenient().when(payment.toState()).thenReturn(state);
        org.mockito.Mockito.lenient().when(state.financialAuthorization()).thenReturn(Optional.of(authorization));
        org.mockito.Mockito.lenient().when(state.paymentId()).thenReturn(paymentId);
        org.mockito.Mockito.lenient().when(state.publicPaymentReference()).thenReturn(reference);
        org.mockito.Mockito.lenient().when(state.financialInstitutionCode()).thenReturn(bank);
        org.mockito.Mockito.lenient().when(state.requestedAmount()).thenReturn(amount);
        org.mockito.Mockito.lenient().when(state.debtorAccountReference()).thenReturn(
                new DebtorAccountReference(bank, debtor, "****6789", "v1:" + "a".repeat(64)));

        PostingInstructionIdentity instruction =
                new PostingInstructionIdentity(
                        new PostingInstructionId(UUID.randomUUID()),
                        new PostingIdempotencyKey(
                                "t0:" + UUID.randomUUID()
                        ),
                        amount,
                        "v1:" + "a".repeat(64),
                        fingerprint
                );

        BankingRequestContext context =
                new BankingRequestContext(
                        CorrelationId.of(
                                UUID.randomUUID().toString()
                        ),
                        FinancialInstitutionCode.of("LRB")
                );

        return new Fixture(
                paymentId,
                reference,
                payment,
                state,
                instruction,
                context,
                requestedAt
        );
    }

    private record Fixture(
            PaymentId paymentId,
            PublicPaymentReference reference,
            Payment payment,
            PaymentState state,
            PostingInstructionIdentity instruction,
            BankingRequestContext context,
            Instant requestedAt
    ) {
    }
}
