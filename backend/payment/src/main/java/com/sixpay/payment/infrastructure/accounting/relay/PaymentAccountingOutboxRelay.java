package com.sixpay.payment.infrastructure.accounting.relay;

import com.sixpay.payment.infrastructure.outbox.PaymentOutboxCompletionService;

import com.sixpay.payment.application.event.PaymentT0AccountingFact;
import com.sixpay.payment.application.port.output.PaymentAccountingProjectionPort;
import com.sixpay.payment.infrastructure.outbox.claim.PaymentOutboxClaimService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Dedicated durable local relay, never publishes account tokens to generic transport. */
public final class PaymentAccountingOutboxRelay {
    private static final Logger LOG = LoggerFactory.getLogger(PaymentAccountingOutboxRelay.class);
    private final String owner = "payment-accounting-" + UUID.randomUUID();
    private final PaymentOutboxClaimService claims;
    private final PaymentOutboxCompletionService completion;
    private final PaymentAccountingProjectionPort projection;
    private final ObjectMapper json;
    private final Clock clock;
    private final int batchSize, maxAttempts;
    private final Duration timeout, retryDelay;

    public PaymentAccountingOutboxRelay(PaymentOutboxClaimService claims, PaymentOutboxCompletionService completion,
            PaymentAccountingProjectionPort projection, ObjectMapper json, Clock clock, int batchSize,
            int maxAttempts, Duration timeout, Duration retryDelay) {
        this.claims=Objects.requireNonNull(claims); this.completion=Objects.requireNonNull(completion);
        this.projection=Objects.requireNonNull(projection); this.json=Objects.requireNonNull(json); this.clock=Objects.requireNonNull(clock);
        if (batchSize < 1 || batchSize > 500 || maxAttempts < 1 || timeout.isNegative() || timeout.isZero()
                || retryDelay.isNegative() || retryDelay.isZero()) throw new IllegalArgumentException("Invalid outbox settings");
        this.batchSize=batchSize; this.maxAttempts=maxAttempts; this.timeout=timeout; this.retryDelay=retryDelay;
    }

    @Scheduled(fixedDelayString = "${sixpay.messaging.outbox.polling-delay:1000}")
    public void poll() {
        Instant now=clock.instant();
        for (var claim : claims.claimAvailableByEventType(PaymentT0AccountingFact.EVENT_TYPE,
                now, now.minus(timeout), batchSize, owner)) {
            try {
                var fact=json.readValue(claim.payload(), PaymentT0AccountingFact.class);
                if (claim.schemaVersion()!=1 || fact.schemaVersion()!=1
                        || !claim.eventId().equals(fact.eventId()) || !claim.aggregateId().equals(fact.paymentId())
                        || !PaymentT0AccountingFact.EVENT_TYPE.equals(claim.eventType())) {
                    throw new IllegalArgumentException("Accounting outbox identity mismatch");
                }
                projection.project(fact);
                completion.markPublished(claim.eventId(), owner, clock.instant());
            } catch (RuntimeException failure) {
                Instant failedAt=clock.instant();
                String diagnostic=failure.getClass().getSimpleName();
                if (claim.attempt()>=maxAttempts) {
                    completion.markDead(claim.eventId(), owner, diagnostic, failedAt);
                } else {
                    completion.markRetryableFailure(claim.eventId(), owner, diagnostic, failedAt,
                            failedAt.plus(retryDelay.multipliedBy(claim.attempt())));
                }
                LOG.warn("Accounting outbox delivery failed: eventId={}, attempt={}",claim.eventId(),claim.attempt());
            }
        }
    }
}
