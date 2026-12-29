package com.sixpay.payment.infrastructure.reporting;

import com.sixpay.payment.application.event.PaymentAuditFact;
import com.sixpay.payment.application.port.output.PaymentAuditProjectionPort;
import com.sixpay.payment.infrastructure.outbox.PaymentOutboxCompletionService;
import com.sixpay.payment.infrastructure.outbox.claim.PaymentOutboxClaim;
import com.sixpay.payment.infrastructure.outbox.claim.PaymentOutboxClaimService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PaymentAuditOutboxRelayTest {
    private final Instant now = Instant.parse("2026-08-07T20:00:00Z");
    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();
    private final PaymentOutboxClaimService claims = mock(PaymentOutboxClaimService.class);
    private final PaymentOutboxCompletionService completion = mock(PaymentOutboxCompletionService.class);
    private final PaymentAuditProjectionPort projection = mock(PaymentAuditProjectionPort.class);
    private final PaymentAuditFact fact = new PaymentAuditFact(UUID.randomUUID(), UUID.randomUUID(),
            "PAY-0123456789ABCDEFGHJKMNPQRS", "PaymentReceived", "RECEIVED", 1, 1,
            UUID.randomUUID().toString(), now, "REGIONAL");
    private final PaymentAuditOutboxRelay relay = new PaymentAuditOutboxRelay(claims, completion,
            projection, json, Clock.fixed(now, ZoneOffset.UTC), 10, 3, Duration.ofMinutes(1), Duration.ofSeconds(2));

    private void claim(int attempt, boolean valid) {
        when(claims.claimAvailableByEventType(eq(PaymentAuditFact.EVENT_TYPE), eq(now),
                eq(now.minusSeconds(60)), eq(10), anyString())).thenAnswer(invocation ->
                List.of(new PaymentOutboxClaim(valid ? fact.deliveryId() : UUID.randomUUID(),
                        fact.paymentId(), "PAYMENT", PaymentAuditFact.EVENT_TYPE, 1,
                        fact.correlationId(), json.writeValueAsString(fact), now, attempt,
                        now, invocation.getArgument(4))));
    }

    @Test
    void acknowledgesOnlyAfterProjection() {
        claim(1, true);
        relay.poll();
        var order = inOrder(projection, completion);
        order.verify(projection).project(fact);
        order.verify(completion).markPublished(eq(fact.deliveryId()), anyString(), eq(now));
    }

    @Test
    void retriesUnavailableProjectionAndStopsAtLimit() {
        claim(1, true);
        doThrow(new IllegalStateException("unavailable")).when(projection).project(fact);
        relay.poll();
        verify(completion).markRetryableFailure(eq(fact.deliveryId()), anyString(),
                eq("AUDIT_PROJECTION_UNAVAILABLE"), eq(now), eq(now.plusSeconds(2)));
        claim(3, true);
        relay.poll();
        verify(completion).markDead(eq(fact.deliveryId()), anyString(),
                eq("AUDIT_PROJECTION_UNAVAILABLE"), eq(now));
        verify(completion, never()).markPublished(any(), anyString(), any());
    }

    @Test
    void rejectsInvalidEnvelopeWithoutCallingProjection() {
        claim(1, false);
        relay.poll();
        verifyNoInteractions(projection);
        verify(completion).markDead(any(), anyString(), eq("INVALID_AUDIT_FACT"), eq(now));
    }
}
