package com.sixpay.payment.infrastructure.outbox;

import com.sixpay.payment.application.event.PaymentT0AccountingFact;
import com.sixpay.payment.application.event.PaymentAuditFact;
import com.sixpay.payment.domain.event.PaymentEventOutcomeRecorded;
import com.sixpay.payment.domain.model.Payment;
import com.sixpay.payment.domain.model.PaymentStatus;
import com.sixpay.payment.domain.model.evidence.PaymentEventOutcome;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEventSnapshot;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import com.sixpay.payment.domain.event.PaymentDomainEvent;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Objects;

/**
 * Legacy mapper for the canonical Payment domain-event outbox contract.
 *
 * <p>The persisted event type is a stable logical identifier and never the
 * concrete Java class name. Observed Customer projection events are created
 * separately through PaymentObservedCustomerProjectionEventMapper.</p>
 */
@Component
public final class PaymentDomainEventMapper {

    static final int CURRENT_SCHEMA_VERSION = 1;

    static final String PAYMENT_DOMAIN_EVENT_TYPE =
            "payment.domain-event";

    private final ObjectMapper objectMapper;

    public PaymentDomainEventMapper(
            ObjectMapper objectMapper
    ) {
        this.objectMapper = Objects.requireNonNull(
                objectMapper,
                "Object mapper is required"
        );
    }

    public PaymentOutboxEntity toOutboxEntity(
            PaymentDomainEvent event,
            Instant createdAt
    ) {
        Objects.requireNonNull(
                event,
                "Payment domain event is required"
        );

        Objects.requireNonNull(
                createdAt,
                "Outbox creation instant is required"
        );

        if (createdAt.isBefore(event.occurredAt())) {
            throw new IllegalArgumentException(
                    "Outbox creation instant must not precede "
                            + "the event occurrence instant"
            );
        }

        return PaymentOutboxEntity.create(
                event.eventId(),
                event.paymentId().value(),
                PAYMENT_DOMAIN_EVENT_TYPE,
                CURRENT_SCHEMA_VERSION,
                event.correlationId().value(),
                serialize(event),
                event.occurredAt(),
                createdAt
        );
    }

    public PaymentOutboxEntity toAccountingOutboxEntity(Payment payment,
            PaymentEventOutcomeRecorded outcome, PaymentFinancialEventSnapshot snapshot, Instant stagedAt) {
        var state = payment.toState();
        if (payment.status() != PaymentStatus.POSTED_PENDING_TFJ || outcome.outcome() != PaymentEventOutcome.COMPLETED
                || outcome.principalBankReference() == null || outcome.accountingDate() == null) {
            throw new IllegalStateException("Accounting input requires completed T0");
        }
        state.financialAuthorization().orElseThrow().requirePayment(state, snapshot);
        UUID eventId = UUID.nameUUIDFromBytes(("PaymentT0FinalizedForAccounting|" + snapshot.snapshotId())
                .getBytes(StandardCharsets.UTF_8));
        var fact = new PaymentT0AccountingFact(eventId, outcome.occurredAt(), 1, payment.id().value(),
                payment.publicPaymentReference().value(), state.initiationContext().orElseThrow().optionalApplicationId().orElseThrow(),
                state.financialInstitutionCode().value(), payment.status().name(), outcome.outcome().name(),
                outcome.principalBankReference(), outcome.observedAt(), outcome.accountingDate(), snapshot.snapshotId(),
                snapshot.snapshotVersion(), snapshot.finalizedAt().orElseThrow(), snapshot.debtorAccountReference(),
                snapshot.creditorAccountReference(), snapshot.requestedAmount().amount(),
                snapshot.requestedAmount().currency().getCurrencyCode(), outcome.observedAt(),
                snapshot.entries().stream().map(e -> new PaymentT0AccountingFact.Entry(e.entrySnapshotId(), e.sequence(),
                        e.direction().name(), e.accountReference(), e.amount().amount(),
                        e.amount().currency().getCurrencyCode(), e.createdAt())).toList());
        try {
            return PaymentOutboxEntity.create(eventId, payment.id().value(), PaymentT0AccountingFact.EVENT_TYPE,
                    1, outcome.correlationId().value(), objectMapper.writeValueAsString(fact), fact.occurredAt(),
                    stagedAt.isBefore(fact.occurredAt()) ? fact.occurredAt() : stagedAt);
        } catch (JacksonException failure) {
            throw new PaymentOutboxMappingException("Cannot serialize accounting input", failure);
        }
    }

    public PaymentOutboxEntity toAuditOutboxEntity(
            PaymentDomainEvent event, String financialInstitutionCode, Instant stagedAt) {
        var fact = new PaymentAuditFact(event.eventId(), event.paymentId().value(),
                event.paymentReference().value(), event.getClass().getSimpleName(),
                event.paymentStatus().name(), event.aggregateVersion(), event.eventSequence(),
                event.correlationId().value(), event.occurredAt(), financialInstitutionCode);
        try {
            return PaymentOutboxEntity.create(fact.deliveryId(), fact.paymentId(),
                    PaymentAuditFact.EVENT_TYPE, PaymentAuditFact.SCHEMA_VERSION,
                    fact.correlationId(), objectMapper.writeValueAsString(fact), fact.occurredAt(),
                    stagedAt.isBefore(fact.occurredAt()) ? fact.occurredAt() : stagedAt);
        } catch (JacksonException failure) {
            throw new PaymentOutboxMappingException("Cannot serialize audit projection fact", failure);
        }
    }

    private String serialize(
            PaymentDomainEvent event
    ) {
        try {
            return objectMapper.writeValueAsString(
                    event
            );
        } catch (JacksonException exception) {
            throw new PaymentOutboxMappingException(
                    "Cannot serialize Payment domain event "
                            + event.eventId(),
                    exception
            );
        }
    }
}
