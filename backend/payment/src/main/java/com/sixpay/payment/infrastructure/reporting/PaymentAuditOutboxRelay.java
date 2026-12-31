package com.sixpay.payment.infrastructure.reporting;

import com.sixpay.payment.application.event.PaymentAuditFact;
import com.sixpay.payment.application.port.output.PaymentAuditProjectionPort;
import com.sixpay.payment.infrastructure.outbox.PaymentOutboxCompletionService;
import com.sixpay.payment.infrastructure.outbox.claim.PaymentOutboxClaim;
import com.sixpay.payment.infrastructure.outbox.claim.PaymentOutboxClaimService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Dedicated relay, isolated from financial workflow publication and callbacks. */
public final class PaymentAuditOutboxRelay {
    private static final Logger LOG = LoggerFactory.getLogger(PaymentAuditOutboxRelay.class);
    private final String owner = "payment-audit-" + UUID.randomUUID();
    private final PaymentOutboxClaimService claims;
    private final PaymentOutboxCompletionService completion;
    private final PaymentAuditProjectionPort projection;
    private final ObjectMapper json;
    private final Clock clock;
    private final int batchSize;
    private final int maxAttempts;
    private final Duration timeout;
    private final Duration retryDelay;

    public PaymentAuditOutboxRelay(PaymentOutboxClaimService claims,
            PaymentOutboxCompletionService completion, PaymentAuditProjectionPort projection,
            ObjectMapper json, Clock clock, int batchSize, int maxAttempts,
            Duration timeout, Duration retryDelay) {
        this.claims = Objects.requireNonNull(claims);
        this.completion = Objects.requireNonNull(completion);
        this.projection = Objects.requireNonNull(projection);
        this.json = Objects.requireNonNull(json);
        this.clock = Objects.requireNonNull(clock);
        if (batchSize < 1 || batchSize > 500 || maxAttempts < 1
                || timeout.isZero() || timeout.isNegative()
                || retryDelay.isZero() || retryDelay.isNegative()) {
            throw new IllegalArgumentException("Invalid audit relay settings");
        }
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
        this.timeout = timeout;
        this.retryDelay = retryDelay;
    }

    @Scheduled(fixedDelayString = "${sixpay.messaging.outbox.polling-delay:1000}")
    public void poll() {
        Instant now = clock.instant();
        for (var claim : claims.claimAvailableByEventType(PaymentAuditFact.EVENT_TYPE,
                now, now.minus(timeout), batchSize, owner)) {
            deliver(claim);
        }
    }

    private void deliver(PaymentOutboxClaim claim) {
        try {
            var fact = json.readValue(claim.payload(), PaymentAuditFact.class);
            if (fact == null || fact.evidenceId() == null
                    || !claim.eventId().equals(fact.deliveryId())
                    || !claim.aggregateId().equals(fact.paymentId())
                    || !claim.correlationId().equals(fact.correlationId())
                    || fact.occurredAt() == null
                    || Duration.between(claim.occurredAt(), fact.occurredAt()).abs()
                            .compareTo(Duration.ofNanos(1000)) >= 0
                    || !PaymentAuditFact.EVENT_TYPE.equals(claim.eventType())
                    || claim.schemaVersion() != PaymentAuditFact.SCHEMA_VERSION) {
                throw new IllegalArgumentException("Invalid audit envelope");
            }
            projection.project(fact);
        } catch (JacksonException | IllegalArgumentException failure) {
            fail(claim, "INVALID_AUDIT_FACT", true);
            return;
        } catch (RuntimeException failure) {
            fail(claim, "AUDIT_PROJECTION_UNAVAILABLE", false);
            return;
        }
        completion.markPublished(claim.eventId(), owner, clock.instant());
    }

    private void fail(PaymentOutboxClaim claim, String reason, boolean permanent) {
        Instant now = clock.instant();
        if (permanent || claim.attempt() >= maxAttempts) {
            completion.markDead(claim.eventId(), owner, reason, now);
            LOG.error("Audit projection terminal failure: eventId={}, reason={}", claim.eventId(), reason);
        } else {
            completion.markRetryableFailure(claim.eventId(), owner, reason, now,
                    now.plus(retryDelay.multipliedBy(claim.attempt())));
            LOG.warn("Audit projection retry: eventId={}, attempt={}", claim.eventId(), claim.attempt());
        }
    }
}
