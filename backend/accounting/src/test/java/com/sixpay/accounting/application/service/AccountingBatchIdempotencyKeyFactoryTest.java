package com.sixpay.accounting.application.service;

import com.sixpay.accounting.domain.model.AccountingCandidateProjection;
import com.sixpay.accounting.domain.model.TresorPayPaymentStatusEvidence;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AccountingBatchIdempotencyKeyFactoryTest {

    private final AccountingBatchIdempotencyKeyFactory factory =
            new AccountingBatchIdempotencyKeyFactory();

    @Test
    void keyIsStableRegardlessOfCandidateOrder() {
        AccountingCandidateProjection first = candidate(
                "7ed75090-8af7-4dfa-9b62-8e4dca73501a",
                "PAY-1"
        );
        AccountingCandidateProjection second = candidate(
                "43d7e460-4ca7-4ed1-8603-9f11fb62dd65",
                "PAY-2"
        );

        var key1 = factory.createFromProjections(
                "LAREGIONALE",
                LocalDate.of(2026, 8, 7),
                List.of(first, second)
        );

        var key2 = factory.createFromProjections(
                "LAREGIONALE",
                LocalDate.of(2026, 8, 7),
                List.of(second, first)
        );

        assertEquals(key1, key2);
    }

    private static AccountingCandidateProjection candidate(
            String paymentId,
            String reference
    ) {
        return new AccountingCandidateProjection(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.fromString(paymentId),
                reference,
                "TRESORPAY",
                "LAREGIONALE",
                "AMP-" + reference,
                Instant.parse("2026-08-07T12:03:00Z"),
                LocalDate.of(2026, 8, 7),
                UUID.nameUUIDFromBytes(("snapshot-" + reference).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                "v2",
                Instant.parse("2026-08-07T12:03:00Z"),
                "00001-12345678901-42",
                "00001-98765432109-17",
                new BigDecimal("10000"),
                Currency.getInstance("XAF"),
                Instant.parse("2026-08-07T12:00:00Z"),
                Instant.parse("2026-08-07T12:03:00Z"),
                null,
                new TresorPayPaymentStatusEvidence(
                        reference,
                        "TX-" + reference,
                        "COMPLETED",
                        "BANK_TRANSFER",
                        "AMP-" + reference,
                        true,
                        true,
                        Instant.parse("2026-08-07T12:04:00Z"),
                        null,
                        Instant.parse("2026-08-07T12:05:00Z"),
                        reference,
                        "corr-" + reference
                ),
                List.of(
                        new AccountingCandidateProjection.Entry(
                                UUID.nameUUIDFromBytes(("debit-" + reference).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                                1, "DEBIT", "00001-12345678901-42",
                                new BigDecimal("10000"), Currency.getInstance("XAF"),
                                Instant.parse("2026-08-07T12:03:00Z")
                        ),
                        new AccountingCandidateProjection.Entry(
                                UUID.nameUUIDFromBytes(("credit-" + reference).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                                2, "CREDIT", "00001-98765432109-17",
                                new BigDecimal("10000"), Currency.getInstance("XAF"),
                                Instant.parse("2026-08-07T12:03:00Z")
                        )
                )
        );
    }
}
