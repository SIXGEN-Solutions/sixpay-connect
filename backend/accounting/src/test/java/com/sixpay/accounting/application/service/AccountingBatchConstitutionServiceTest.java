package com.sixpay.accounting.application.service;

import com.sixpay.accounting.application.port.output.AccountingCandidateProjectionRepository;
import com.sixpay.accounting.domain.model.AccountingCandidateProjection;
import com.sixpay.accounting.domain.model.AccountingBatch;
import com.sixpay.accounting.domain.model.AccountingBatchId;
import com.sixpay.accounting.domain.model.AccountingBatchIdempotencyKey;
import com.sixpay.accounting.domain.model.TresorPayPaymentStatusEvidence;
import com.sixpay.accounting.domain.policy.AccountingCutoffMode;
import com.sixpay.accounting.domain.policy.DailyAccountingCutoffPolicy;
import com.sixpay.accounting.domain.policy.VerifiedTresorPayStatusEligibilityPolicy;
import com.sixpay.accounting.domain.repository.AccountingBatchRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class AccountingBatchConstitutionServiceTest {

    private static final Instant NOW =
            Instant.parse("2026-08-07T23:10:00Z");

    @Test
    void persistsOnlyUnassignedCandidates() {
        AccountingCandidateProjection first =
                candidate(
                        "7ed75090-8af7-4dfa-9b62-8e4dca73501a",
                        "PAY-1"
                );
        AccountingCandidateProjection second =
                candidate(
                        "43d7e460-4ca7-4ed1-8603-9f11fb62dd65",
                        "PAY-2"
                );

        FakeRepository repository =
                new FakeRepository();
        repository.assigned.add(
                first.paymentId()
        );

        AccountingBatchConstitutionService service =
                service(
                        new FakeCandidateProjectionRepository(List.of(
                                first,
                                second
                        )),
                        repository
                );

        AccountingBatch batch = service.constitute(
                NOW,
                AccountingCutoffMode.MANUAL,
                Optional.of(
                        LocalDate.of(2026, 8, 7)
                ),
                "LAREGIONALE"
        );

        assertEquals(1, batch.items().size());
        assertEquals(
                second.paymentId(),
                batch.items()
                        .getFirst()
                        .paymentId()
        );
        assertEquals(1, repository.saved.size());
    }

    @Test
    void returnsExistingBatchForSameIdempotencyKey() {
        AccountingCandidateProjection first =
                candidate(
                        "7ed75090-8af7-4dfa-9b62-8e4dca73501a",
                        "PAY-1"
                );

        FakeRepository repository =
                new FakeRepository();

        AccountingBatchConstitutionService service =
                service(
                        new FakeCandidateProjectionRepository(List.of(first)),
                        repository
                );

        AccountingBatch created = service.constitute(
                NOW,
                AccountingCutoffMode.MANUAL,
                Optional.of(
                        LocalDate.of(2026, 8, 7)
                ),
                "LAREGIONALE"
        );

        repository.assigned.clear();

        AccountingBatch same = service.constitute(
                NOW,
                AccountingCutoffMode.MANUAL,
                Optional.of(
                        LocalDate.of(2026, 8, 7)
                ),
                "LAREGIONALE"
        );

        assertSame(created, same);
        assertEquals(1, repository.saved.size());
    }

    private static AccountingBatchConstitutionService service(
            AccountingCandidateProjectionRepository source,
            AccountingBatchRepository repository
    ) {
        Clock clock = Clock.fixed(
                NOW,
                ZoneOffset.UTC
        );

        return new AccountingBatchConstitutionService(
                new DailyAccountingCutoffPolicy(
                        ZoneId.of("Africa/Douala"),
                        LocalTime.of(23, 0)
                ),
                source,
                new AccountingBatchBuilder(
                        new VerifiedTresorPayStatusEligibilityPolicy(),
                        new AccountingBatchIdempotencyKeyFactory(),
                        clock
                ),
                repository
        );
    }

    private static AccountingCandidateProjection candidate(
            String id,
            String reference
    ) {
        return new AccountingCandidateProjection(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.fromString(id),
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


    private static final class FakeCandidateProjectionRepository
            implements AccountingCandidateProjectionRepository {
        private final List<AccountingCandidateProjection> candidates;
        private final Map<UUID, UUID> assignments = new LinkedHashMap<>();

        private FakeCandidateProjectionRepository(List<AccountingCandidateProjection> candidates) {
            this.candidates = candidates;
        }

        @Override
        public Optional<AccountingCandidateProjection> findByEventId(UUID eventId) {
            return Optional.empty();
        }
        @Override
        public Optional<AccountingCandidateProjection> findByBusinessIdentity(UUID paymentId, UUID financialSnapshotId) {
            return Optional.empty();
        }
        @Override
        public AccountingCandidateProjection save(AccountingCandidateProjection projection) {
            return projection;
        }
        @Override
        public List<AccountingCandidateProjection> findEligibleUnbatched(
                com.sixpay.accounting.domain.policy.AccountingSelectionWindow window) {
            return candidates;
        }
        @Override
        public List<AccountingCandidateProjection> findUnbatchedForVerification(
                com.sixpay.accounting.domain.policy.AccountingSelectionWindow window) {
            return List.of();
        }
        @Override
        public void recordTresorPayEvidence(UUID paymentId, TresorPayPaymentStatusEvidence evidence) {}
        @Override
        public void assignToBatch(UUID paymentId, UUID batchId) {
            UUID previous = assignments.putIfAbsent(paymentId, batchId);
            if (previous != null && !previous.equals(batchId)) {
                throw new IllegalStateException("candidate already assigned");
            }
        }
    }

    private static final class FakeRepository
            implements AccountingBatchRepository {

        private final Map<String, AccountingBatch> byKey =
                new LinkedHashMap<>();

        private final Map<UUID, AccountingBatch> byId =
                new LinkedHashMap<>();

        private final java.util.Set<UUID> assigned =
                new java.util.HashSet<>();

        private final java.util.List<AccountingBatch> saved =
                new java.util.ArrayList<>();

        @Override
        public AccountingBatch save(
                AccountingBatch batch
        ) {
            saved.add(batch);
            byId.put(
                    batch.batchId().value(),
                    batch
            );
            byKey.put(
                    batch.idempotencyKey().value(),
                    batch
            );
            batch.items().forEach(item ->
                    assigned.add(
                            item.paymentId()
                    )
            );
            return batch;
        }

        @Override
        public Optional<AccountingBatch> findById(
                AccountingBatchId batchId
        ) {
            return Optional.ofNullable(
                    byId.get(batchId.value())
            );
        }

        @Override
        public Optional<AccountingBatch>
        findByIdempotencyKey(
                AccountingBatchIdempotencyKey key
        ) {
            return Optional.ofNullable(
                    byKey.get(key.value())
            );
        }

        @Override
        public Set<UUID> findAssignedPaymentIds(
                Set<UUID> paymentIds
        ) {
            return paymentIds.stream()
                    .filter(assigned::contains)
                    .collect(
                            java.util.stream.Collectors
                                    .toUnmodifiableSet()
                    );
        }
    }
}
