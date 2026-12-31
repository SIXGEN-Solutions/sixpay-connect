package com.sixpay.accounting.infrastructure.persistence;

import com.sixpay.accounting.configuration.AccountingModuleConfiguration;
import com.sixpay.accounting.application.port.output.AccountingCandidateProjectionRepository;
import com.sixpay.accounting.application.port.output.AccountingT1OperationalQueryPort;
import com.sixpay.accounting.application.port.output.TfjConfirmationRepository;
import com.sixpay.accounting.application.port.input.TfjOperationalQueryUseCase;
import com.sixpay.accounting.domain.model.TfjConfirmation;
import com.sixpay.accounting.domain.model.TfjMatchStatus;
import com.sixpay.accounting.domain.model.TfjObservationChannel;
import com.sixpay.accounting.domain.model.TfjOperationalCategory;
import com.sixpay.accounting.domain.model.TfjOperationalSnapshot;
import com.sixpay.accounting.domain.model.TfjStatus;
import com.sixpay.accounting.domain.model.AccountingCandidateProjection;
import com.sixpay.accounting.domain.model.AccountingFrozenEntries;
import com.sixpay.accounting.domain.model.TresorPayPaymentStatusEvidence;
import com.sixpay.accounting.events.PaymentT0FinalizedForAccounting;
import com.sixpay.accounting.domain.exception
        .AccountingBatchPersistenceConflictException;
import com.sixpay.accounting.domain.model.AccountingBatch;
import com.sixpay.accounting.domain.model.AccountingBatchId;
import com.sixpay.accounting.domain.model.AccountingBatchIdempotencyKey;
import com.sixpay.accounting.domain.model.AccountingBatchItem;
import com.sixpay.accounting.domain.model.AccountingBatchItemEntry;
import com.sixpay.accounting.domain.model.AccountingBatchItemStatus;
import com.sixpay.accounting.domain.model.AccountingBatchStatus;
import com.sixpay.accounting.domain.model.AccountingBatchTracking;
import com.sixpay.accounting.domain.repository.AccountingBatchRepository;
import com.sixpay.accounting.domain.repository
        .AccountingBatchTrackingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(
        classes = AccountingPersistenceIT.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE
)
@ActiveProfiles("test")
@Testcontainers
class AccountingPersistenceIT {

    @Container
    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(
                    DockerImageName.parse(
                            "postgres:15-alpine"
                    )
            );

    private static final Instant CREATED_AT =
            Instant.parse(
                    "2026-08-09T16:30:00Z"
            );

    private static final LocalDate BUSINESS_DATE =
            LocalDate.of(
                    2026,
                    8,
                    9
            );

    @DynamicPropertySource
    static void databaseProperties(
            DynamicPropertyRegistry registry
    ) {
        registry.add(
                "spring.datasource.url",
                POSTGRES::getJdbcUrl
        );

        registry.add(
                "spring.datasource.username",
                POSTGRES::getUsername
        );

        registry.add(
                "spring.datasource.password",
                POSTGRES::getPassword
        );
    }

    @Autowired
    private AccountingBatchRepository batchRepository;

    @Autowired
    private AccountingCandidateProjectionRepository candidateRepository;

    @Autowired
    private AccountingBatchTrackingRepository trackingRepository;

    @Autowired
    private TfjConfirmationRepository tfjRepository;

    @Autowired
    private TfjOperationalQueryUseCase tfjQuery;

    @Autowired
    private AccountingT1OperationalQueryPort t1Query;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AccountingBatchSpringDataRepository
            springDataRepository;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("""
        TRUNCATE TABLE
            accounting_batch_item_tracking,
            accounting_batch_tracking,
            accounting_batch_items,
            accounting_batches,
            accounting_payment_candidates,
            accounting_tfj_confirmations
        RESTART IDENTITY CASCADE
        """);
    }

    @Test
    void persistsAndReloadsBatchFromPostgreSql() {
        AccountingBatch batch =
                batch(
                        "11111111-1111-4111-8111-111111111111",
                        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
                                + "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                        "21111111-1111-4111-8111-111111111111",
                        "PAY-ACC-001"
                );

        AccountingBatch saved =
                batchRepository.save(
                        batch
                );

        AccountingBatch reloaded =
                batchRepository
                        .findById(
                                batch.batchId()
                        )
                        .orElseThrow();

        assertThat(
                saved.batchId()
        ).isEqualTo(
                reloaded.batchId()
        );

        assertThat(
                saved.idempotencyKey()
        ).isEqualTo(
                reloaded.idempotencyKey()
        );

        assertThat(
                saved.businessDate()
        ).isEqualTo(
                reloaded.businessDate()
        );

        assertThat(
                saved.financialInstitutionCode()
        ).isEqualTo(
                reloaded.financialInstitutionCode()
        );

        assertThat(
                saved.createdAt()
        ).isEqualTo(
                reloaded.createdAt()
        );

        assertThat(
                saved.status()
        ).isEqualTo(
                reloaded.status()
        );

        assertThat(
                reloaded.items()
        ).hasSize(1);

        AccountingBatchItem savedItem =
                saved.items()
                        .getFirst();

        AccountingBatchItem reloadedItem =
                reloaded.items()
                        .getFirst();

        assertThat(
                savedItem.paymentId()
        ).isEqualTo(
                reloadedItem.paymentId()
        );

        assertThat(
                savedItem.publicPaymentReference()
        ).isEqualTo(
                reloadedItem.publicPaymentReference()
        );

        assertThat(
                savedItem.partnerId()
        ).isEqualTo(
                reloadedItem.partnerId()
        );

        assertThat(
                savedItem.amount()
        ).isEqualByComparingTo(
                reloadedItem.amount()
        );

        assertThat(
                savedItem.currency()
        ).isEqualTo(
                reloadedItem.currency()
        );

        assertThat(
                savedItem.paymentOccurredAt()
        ).isEqualTo(
                reloadedItem.paymentOccurredAt()
        );

        assertThat(
                savedItem.paymentBusinessDate()
        ).isEqualTo(
                reloadedItem.paymentBusinessDate()
        );

        assertThat(
                savedItem.bankPostingReference()
        ).isEqualTo(
                reloadedItem.bankPostingReference()
        );

        assertThat(
                savedItem.tresorPayStatus()
        ).isEqualTo(
                reloadedItem.tresorPayStatus()
        );

        assertThat(
                savedItem.tresorPayStatusCheckedAt()
        ).isEqualTo(
                reloadedItem.tresorPayStatusCheckedAt()
        );

        assertThat(
                savedItem.status()
        ).isEqualTo(
                reloadedItem.status()
        );

        assertThat(
                batchRepository
                        .findByIdempotencyKey(
                                batch.idempotencyKey()
                        )
        ).contains(
                reloaded
        );

        assertThat(
                batchRepository
                        .findAssignedPaymentIds(
                                Set.of(
                                        batch.items()
                                                .getFirst()
                                                .paymentId()
                                )
                        )
        ).containsExactly(
                batch.items()
                        .getFirst()
                        .paymentId()
        );
    }

    @Test
    void persistsAllTenV2EntriesThroughCandidateAndBatchInSequence() {
        var currency = Currency.getInstance("XAF");
        var lines = new java.util.ArrayList<PaymentT0FinalizedForAccounting.Entry>();
        String[] accounts = {"00001-000111-01", "00001-000999-01", "00002-000999-01",
                "00002-000220-01", "00001-000999-01", "00002-000999-01",
                "00002-000221-01", "00001-000999-01", "00002-000999-01", "00002-000222-01"};
        String[] directions = {"DEBIT", "CREDIT", "DEBIT", "CREDIT", "CREDIT",
                "DEBIT", "CREDIT", "CREDIT", "DEBIT", "CREDIT"};
        String[] amounts = {"101789", "100000", "100000", "100000", "1500",
                "1500", "1500", "289", "289", "289"};
        for (int i = 0; i < accounts.length; i++) {
            lines.add(new PaymentT0FinalizedForAccounting.Entry(UUID.randomUUID(), i + 1, directions[i],
                    accounts[i], new BigDecimal(amounts[i]), currency, CREATED_AT));
        }
        var event = new PaymentT0FinalizedForAccounting(UUID.randomUUID(), CREATED_AT, 1,
                UUID.randomUUID(), "PAY-ACC-V2", "TRESORPAY", "LAREGIONALE",
                "POSTED_PENDING_TFJ", "COMPLETED", "BANK-V2", CREATED_AT, BUSINESS_DATE,
                UUID.randomUUID(), "v2", CREATED_AT, accounts[0], accounts[3],
                new BigDecimal("100000"), currency, CREATED_AT, lines);
        candidateRepository.save(AccountingCandidateProjection.from(event, CREATED_AT));
        candidateRepository.recordTresorPayEvidence(event.paymentId(),
                new TresorPayPaymentStatusEvidence("PAY-ACC-V2", "TX-V2", "COMPLETED", "BANK_TRANSFER",
                        "BANK-V2", true, true, CREATED_AT, null, CREATED_AT, "PAY-ACC-V2", "corr"));
        var candidate = candidateRepository.findByBusinessIdentity(event.paymentId(), event.financialSnapshotId())
                .orElseThrow();
        assertThat(candidate.entries()).hasSize(10);
        assertThat(AccountingFrozenEntries.sameEntries(lines, candidate.entries())).isTrue();
        var item = AccountingBatchItem.from(candidate);
        var batch = new AccountingBatch(AccountingBatchId.newId(),
                new AccountingBatchIdempotencyKey("a".repeat(64)), BUSINESS_DATE, "LAREGIONALE",
                CREATED_AT, AccountingBatchStatus.NOT_COMPLETED, List.of(item));
        batchRepository.save(batch);
        var reloaded = batchRepository.findById(batch.batchId()).orElseThrow().items().getFirst();
        assertThat(reloaded.entries()).hasSize(10);
        assertThat(AccountingFrozenEntries.sameEntries(lines, reloaded.entries())).isTrue();
        assertThat(reloaded.amount()).isEqualByComparingTo(new BigDecimal("100000"));
    }

    @Test
    void searchesAccountingBatchesAgainstPostgreSql() {
        AccountingBatch batch =
                batch(
                        "17777777-7777-4777-8777-777777777777",
                        "ffffffffffffffffffffffffffffffff"
                                + "ffffffffffffffffffffffffffffffff",
                        "27777777-7777-4777-8777-777777777777",
                        "PAY-ACC-007"
                );

        batchRepository.save(
                batch
        );

        var result =
                springDataRepository
                        .findAllByBusinessDateAndStatus(
                                BUSINESS_DATE,
                                AccountingBatchStatus
                                        .NOT_COMPLETED,
                                PageRequest.of(
                                        0,
                                        20,
                                        Sort.by(
                                                Sort.Direction.DESC,
                                                "createdAt"
                                        )
                                )
                        );

        assertThat(
                result.getTotalElements()
        ).isEqualTo(
                1
        );

        assertThat(
                result.getContent()
        )
                .singleElement()
                .satisfies(
                        entity -> {
                            assertThat(
                                    entity.id()
                            ).isEqualTo(
                                    batch.batchId()
                                            .value()
                            );

                            assertThat(
                                    entity.status()
                            ).isEqualTo(
                                    AccountingBatchStatus
                                            .NOT_COMPLETED
                            );

                            assertThat(
                                    entity.businessDate()
                            ).isEqualTo(
                                    BUSINESS_DATE
                            );
                        }
                );
    }

    @Test
    void persistsAndReloadsTrackingFromPostgreSql() {
        AccountingBatch batch =
                batch(
                        "12222222-2222-4222-8222-222222222222",
                        "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
                                + "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                        "22222222-2222-4222-8222-222222222222",
                        "PAY-ACC-002"
                );

        batchRepository.save(
                batch
        );

        AccountingBatchTracking tracking =
                AccountingBatchTracking
                        .ready(
                                batch.batchId()
                        )
                        .submissionAttempted(
                                CREATED_AT
                        )
                        .outcomeUnknown(
                                CREATED_AT.plusSeconds(
                                        5
                                ),
                                "ACCOUNTING_TIMEOUT"
                        );

        trackingRepository.save(
                tracking
        );

        AccountingBatchTracking reloaded =
                trackingRepository
                        .findByBatchId(
                                batch.batchId()
                        )
                        .orElseThrow();

        assertThat(
                reloaded
        ).isEqualTo(
                tracking
        );
    }

    @Test
    void rejectsDuplicateIdempotencyKey() {
        AccountingBatch first =
                batch(
                        "13333333-3333-4333-8333-333333333333",
                        "cccccccccccccccccccccccccccccccc"
                                + "cccccccccccccccccccccccccccccccc",
                        "23333333-3333-4333-8333-333333333333",
                        "PAY-ACC-003"
                );

        AccountingBatch second =
                batch(
                        "14444444-4444-4444-8444-444444444444",
                        "cccccccccccccccccccccccccccccccc"
                                + "cccccccccccccccccccccccccccccccc",
                        "24444444-4444-4444-8444-444444444444",
                        "PAY-ACC-004"
                );

        batchRepository.save(
                first
        );

        assertThatThrownBy(
                () ->
                        batchRepository.save(
                                second
                        )
        ).isInstanceOf(
                AccountingBatchPersistenceConflictException.class
        );
    }

    @Test
    void rejectsPaymentAssignedToAnotherBatch() {
        UUID duplicatedPaymentId =
                UUID.fromString(
                        "25555555-5555-4555-8555-555555555555"
                );

        AccountingBatch first =
                batch(
                        "15555555-5555-4555-8555-555555555555",
                        "dddddddddddddddddddddddddddddddd"
                                + "dddddddddddddddddddddddddddddddd",
                        duplicatedPaymentId.toString(),
                        "PAY-ACC-005"
                );

        AccountingBatch second =
                batch(
                        "16666666-6666-4666-8666-666666666666",
                        "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
                                + "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee",
                        duplicatedPaymentId.toString(),
                        "PAY-ACC-006"
                );

        batchRepository.save(
                first
        );

        assertThatThrownBy(
                () ->
                        batchRepository.save(
                                second
                        )
        ).isInstanceOf(
                AccountingBatchPersistenceConflictException.class
        );
    }

    @Test
    void tfjOperationalSearchReturnsEmptyPageWithoutFilters() {
        var page = tfjQuery.search(null, null, null, null, 0, 20);
        assertThat(page.content()).isEmpty();
        assertThat(page.totalElements()).isZero();
        assertThat(page.totalPages()).isZero();

        var byDate = tfjQuery.search(BUSINESS_DATE, null, null, null, 0, 20);
        assertThat(byDate.content()).isEmpty();
        assertThat(byDate.totalElements()).isZero();

        var byCategory = tfjQuery.search(
                null, TfjOperationalCategory.QUARANTINED_UNMATCHED,
                null, null, 0, 20
        );
        assertThat(byCategory.content()).isEmpty();
        assertThat(byCategory.totalElements()).isZero();

        // The existing T1 paginated query must still support omitted filters.
        var t1 = t1Query.search(null, null, 0, 20);
        assertThat(t1.content()).isEmpty();
        assertThat(t1.totalElements()).isZero();
    }

    @Test
    void tfjOperationalSearchCombinesOptionalFiltersAndPreservesOrderAndTotals() {
        var first = tfjConfirmation(
                "11111111-1111-4111-8111-111111111111",
                BUSINESS_DATE, "PAY-Alpha-001", "BANK-787-001",
                CREATED_AT, TfjMatchStatus.UNMATCHED
        );
        var second = tfjConfirmation(
                "22222222-2222-4222-8222-222222222222",
                BUSINESS_DATE, "PAY-Beta-002", "BANK-787-002",
                CREATED_AT, TfjMatchStatus.MATCHED
        );
        var newest = tfjConfirmation(
                "33333333-3333-4333-8333-333333333333",
                BUSINESS_DATE.plusDays(1), "PAY-Alpha-003", "BANK-888-003",
                CREATED_AT.plusSeconds(1), TfjMatchStatus.UNMATCHED
        );
        tfjRepository.save(second);
        tfjRepository.save(newest);
        tfjRepository.save(first);

        // All eight combinations of the three optional database filters.
        assertTfjResults(null, null, null, newest, first, second);
        assertTfjResults(BUSINESS_DATE, null, null, first, second);
        assertTfjResults(null, "aLpHa", null, newest, first);
        assertTfjResults(null, null, "bAnK-787", first, second);
        assertTfjResults(BUSINESS_DATE, "alpha", null, first);
        assertTfjResults(BUSINESS_DATE, null, "787", first, second);
        assertTfjResults(null, "alpha", "888", newest);
        assertTfjResults(BUSINESS_DATE, "alpha", "787", first);
        assertTfjResults(BUSINESS_DATE, "missing", null);

        // A full first page forces the count query; the two equal timestamps
        // must be ordered by confirmationId ascending.
        var page = tfjQuery.search(null, null, null, null, 0, 1);
        assertThat(page.content()).extracting(TfjOperationalSnapshot::confirmationId)
                .containsExactly(newest.confirmationId());
        assertThat(page.totalElements()).isEqualTo(3);
        assertThat(page.totalPages()).isEqualTo(3);

        var next = tfjQuery.search(null, null, null, null, 1, 1);
        assertThat(next.content()).extracting(TfjOperationalSnapshot::confirmationId)
                .containsExactly(first.confirmationId());
        assertThat(next.totalElements()).isEqualTo(3);

        var countWithFilters = tfjQuery.search(BUSINESS_DATE, null, null, "787", 0, 1);
        assertThat(countWithFilters.totalElements()).isEqualTo(2);

        var end = tfjQuery.search(null, null, null, null, 3, 1);
        assertThat(end.content()).isEmpty();
        assertThat(end.totalElements()).isEqualTo(3);
    }

    @Test
    void tfjCategorySearchUsesSameFiltersAndPaginatesAfterCategorySelection() {
        var older = tfjConfirmation(
                "11111111-1111-4111-8111-111111111111",
                BUSINESS_DATE, "PAY-ALPHA-001", "BANK-787-001",
                CREATED_AT, TfjMatchStatus.UNMATCHED
        );
        var newest = tfjConfirmation(
                "22222222-2222-4222-8222-222222222222",
                BUSINESS_DATE, "PAY-ALPHA-002", "BANK-787-002",
                CREATED_AT.plusSeconds(1), TfjMatchStatus.UNMATCHED
        );
        var matched = tfjConfirmation(
                "33333333-3333-4333-8333-333333333333",
                BUSINESS_DATE, "PAY-ALPHA-003", "BANK-787-003",
                CREATED_AT.plusSeconds(2), TfjMatchStatus.MATCHED
        );
        tfjRepository.save(older);
        tfjRepository.save(newest);
        tfjRepository.save(matched);

        var unfiltered = tfjQuery.search(
                null, TfjOperationalCategory.QUARANTINED_UNMATCHED, null, null, 0, 1
        );
        assertThat(unfiltered.content()).extracting(TfjOperationalSnapshot::confirmationId)
                .containsExactly(newest.confirmationId());
        assertThat(unfiltered.totalElements()).isEqualTo(2);

        var filtered = tfjQuery.search(
                BUSINESS_DATE, TfjOperationalCategory.QUARANTINED_UNMATCHED,
                " alpha ", " 787 ", 1, 1
        );
        assertThat(filtered.content()).extracting(TfjOperationalSnapshot::confirmationId)
                .containsExactly(older.confirmationId());
        assertThat(filtered.totalElements()).isEqualTo(2);
        assertThat(filtered.totalPages()).isEqualTo(2);

        var empty = tfjQuery.search(
                BUSINESS_DATE.plusDays(1), TfjOperationalCategory.QUARANTINED_UNMATCHED,
                null, null, 0, 1
        );
        assertThat(empty.content()).isEmpty();
        assertThat(empty.totalElements()).isZero();
    }

    private void assertTfjResults(
            LocalDate date,
            String paymentReference,
            String bankPostingReference,
            TfjConfirmation... expected
    ) {
        var page = tfjQuery.search(date, null, paymentReference, bankPostingReference, 0, 20);
        UUID[] ids = java.util.Arrays.stream(expected)
                .map(TfjConfirmation::confirmationId)
                .toArray(UUID[]::new);
        assertThat(page.content()).extracting(TfjOperationalSnapshot::confirmationId)
                .containsExactly(ids);
        assertThat(page.totalElements()).isEqualTo(expected.length);
        assertThat(tfjRepository.searchOperationalAll(date, paymentReference, bankPostingReference))
                .extracting(TfjConfirmation::confirmationId)
                .containsExactly(ids);
    }

    private static TfjConfirmation tfjConfirmation(
            String id,
            LocalDate date,
            String paymentReference,
            String bankPostingReference,
            Instant receivedAt,
            TfjMatchStatus matchStatus
    ) {
        UUID confirmationId = UUID.fromString(id);
        return new TfjConfirmation(
                confirmationId, "idem-" + id, "hash-" + id, "LAREGIONALE",
                date, paymentReference, bankPostingReference, null,
                TfjStatus.PENDING, receivedAt.minusSeconds(1),
                null, null, null, receivedAt,
                TfjObservationChannel.ASYNC_CALLBACK, "corr-" + id,
                matchStatus, matchStatus == TfjMatchStatus.MATCHED ? confirmationId : null,
                null
        );
    }

    private static AccountingBatch batch(
            String batchId,
            String idempotencyKey,
            String paymentId,
            String paymentReference
    ) {
        return new AccountingBatch(
                new AccountingBatchId(
                        UUID.fromString(
                                batchId
                        )
                ),
                new AccountingBatchIdempotencyKey(
                        idempotencyKey
                ),
                BUSINESS_DATE,
                "LAREGIONALE",
                CREATED_AT,
                AccountingBatchStatus.NOT_COMPLETED,
                List.of(
                        new AccountingBatchItem(
                                UUID.fromString(
                                        paymentId
                                ),
                                paymentReference,
                                "TRESORPAY",
                                new BigDecimal(
                                        "12500.00"
                                ),
                                Currency.getInstance(
                                        "XAF"
                                ),
                                CREATED_AT.minusSeconds(
                                        60
                                ),
                                BUSINESS_DATE,
                                "BANK-POST-001",
                                "SUCCESS",
                                CREATED_AT.minusSeconds(
                                        30
                                ),
                                AccountingBatchItemStatus.PENDING,
                                UUID.randomUUID(), "v2", CREATED_AT.minusSeconds(60),
                                "00001-12345678901-42", "00001-98765432109-17",
                                List.of(
                                        new AccountingBatchItemEntry(UUID.randomUUID(), 1, "DEBIT",
                                                "00001-12345678901-42", new BigDecimal("12500.00"), Currency.getInstance("XAF"), CREATED_AT.minusSeconds(60)),
                                        new AccountingBatchItemEntry(UUID.randomUUID(), 2, "CREDIT",
                                                "00001-98765432109-17", new BigDecimal("12500.00"), Currency.getInstance("XAF"), CREATED_AT.minusSeconds(60))
                                )
                        )
                )
        );
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @ImportAutoConfiguration(
            AccountingModuleConfiguration.class
    )
    static class TestApplication {
    }
}