package com.sixpay.payment.infrastructure.persistence.financial;

import com.sixpay.common.context.CorrelationId;
import com.sixpay.payment.application.service.PaymentFinancialParameterResolutionService;
import com.sixpay.payment.application.service.PaymentFinancialSnapshotGenerationService;
import com.sixpay.payment.domain.model.financial.FinancialAccountReference;
import com.sixpay.payment.infrastructure.banking.amplitude.treasury.FinancialAccountVerificationAdapter;
import com.sixpay.payment.infrastructure.banking.amplitude.treasury.TreasuryAccountLookupResponse;
import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.payment.domain.model.PaymentId;
import com.sixpay.payment.domain.model.PublicPaymentReference;
import com.sixpay.payment.domain.model.financial.FinancialEntryDirection;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEntrySnapshot;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEventSnapshot;
import com.sixpay.payment.domain.repository.PaymentFinancialSnapshotRepository;
import com.sixpay.payment.infrastructure.persistence.PaymentPersistenceException;
import com.sixpay.sharedkernel.domain.valueobject.Money;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(
        classes =
                PaymentFinancialSnapshotPersistenceIT
                        .TestApplication.class,
        webEnvironment =
                SpringBootTest.WebEnvironment.NONE
)
@Testcontainers(disabledWithoutDocker = true)
class PaymentFinancialSnapshotPersistenceIT {

    @Container
    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(
                    DockerImageName.parse(
                            "postgres:15-alpine"
                    )
            );

    private static final UUID PAYMENT_ID =
            UUID.fromString(
                    "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
            );
    private static final Instant T0 =
            Instant.parse("2026-09-06T18:00:00Z");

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
        registry.add(
                "spring.jpa.hibernate.ddl-auto",
                () -> "validate"
        );
    }

    @Autowired
    private PaymentFinancialSnapshotRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @BeforeEach
    void preparePayment() {
        jdbcTemplate.update(
                "DELETE FROM payment_financial_entry_snapshots"
        );
        jdbcTemplate.update(
                "DELETE FROM payment_financial_event_snapshots"
        );
        jdbcTemplate.update(
                "DELETE FROM payments WHERE payment_id = ?",
                PAYMENT_ID
        );

        jdbcTemplate.update(
                "INSERT INTO payments ("
                        + "payment_id,"
                        + "public_payment_reference,"
                        + "payment_source,"
                        + "external_payment_reference,"
                        + "external_subscription_reference,"
                        + "financial_institution_code,"
                        + "requested_amount,"
                        + "requested_currency,"
                        + "status,"
                        + "business_version,"
                        + "received_at,"
                        + "updated_at,"
                        + "finalized_at,"
                        + "state_payload,"
                        + "persistence_version"
                        + ") VALUES ("
                        + "?,"
                        + "'PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV',"
                        + "'TRESOR_PAY',"
                        + "'TP-LOT24-001',"
                        + "'SUB-LOT24-001',"
                        + "'LRB',"
                        + "1000.00,"
                        + "'XAF',"
                        + "'RECEIVED',"
                        + "1,"
                        + "?,"
                        + "?,"
                        + "NULL,"
                        + "CAST('{\"schemaVersion\":1}' AS jsonb),"
                        + "0"
                        + ")",
                PAYMENT_ID,
                OffsetDateTime.ofInstant(
                        T0,
                        ZoneOffset.UTC
                ),
                OffsetDateTime.ofInstant(
                        T0,
                        ZoneOffset.UTC
                )
        );
    }

    @Test
    void persistsAndReloadsFinalizedSnapshotWithEntries() {
        PaymentFinancialEventSnapshot snapshot =
                finalizedSnapshot(
                        "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
                );

        PaymentFinancialEventSnapshot persisted =
                repository.save(snapshot);

        assertEquals(
                snapshot.snapshotId(),
                persisted.snapshotId()
        );
        assertEquals(
                2,
                persisted.entries().size()
        );

        var reloaded =
                repository.findByPaymentId(
                        new PaymentId(PAYMENT_ID)
                );

        assertTrue(reloaded.isPresent());
        assertTrue(
                reloaded.orElseThrow()
                        .sameSnapshot(snapshot)
        );
    }

    @Test
    void v2PersistsAndEnrichesEveryConfiguredAgencyCombinationWithoutReshapingEntries() {
        var debtor = com.sixpay.payment.domain.model.financial.FinancialAccountReference.parse("00001-000111-01");
        var institution = FinancialInstitutionCode.of("LRB");
        var principal = Money.of(new BigDecimal("1000"), "XAF");
        var generator = new com.sixpay.payment.application.service.PaymentFinancialSnapshotGenerationService(UUID::randomUUID);
        // For each tariff mode, exercise all relevant intra/inter-agency combinations.
        for (var mode : com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.CommissionMode.values()) {
            int combinations = mode.name().equals("NONE") ? 2 : 8;
            for (int mask = 0; mask < combinations; mask++) {
                preparePayment();
                var allocations = new java.util.ArrayList<com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.Allocation>();
                allocations.add(allocation(com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.Flow.PRINCIPAL, principal, 0, (mask & 1) != 0));
                if (!mode.name().equals("NONE")) {
                    allocations.add(allocation(com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.Flow.COMMISSION,
                            Money.of(new BigDecimal("100"), "XAF"), 1, (mask & 2) != 0));
                    allocations.add(allocation(com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.Flow.TAX,
                            Money.of(new BigDecimal("20"), "XAF"), 2, (mask & 4) != 0));
                }
                var params = new com.sixpay.payment.domain.model.financial.PaymentFinancialParameters(
                        institution, "001", debtor, principal, mode,
                        switch (mode) { case NONE -> BigDecimal.ZERO; case FIXED -> new BigDecimal("100"); case PERCENT -> new BigDecimal("10"); },
                        mode.name().equals("NONE") ? BigDecimal.ZERO : new BigDecimal("20"), allocations);
                var facts = new com.sixpay.payment.application.service.PaymentFinancialSnapshotGenerationService.PaymentFacts(
                        new PaymentId(PAYMENT_ID), PublicPaymentReference.of("PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV"),
                        institution, "001", principal, debtor, allocations.getFirst().destination());
                var frozen = generator.generate(facts, params, "TECH", T0).snapshot();
                repository.save(frozen);
                var before = repository.findByPaymentId(facts.paymentId()).orElseThrow();
                assertTrue(before.sameSnapshot(frozen));
                var date = java.time.LocalDate.of(2026, 9, 6);
                var transactionTemplate = new TransactionTemplate(transactionManager);

                // First banking outcome enrichment.
                transactionTemplate.executeWithoutResult(status ->
                        repository.enrichCompletedBankingOutcome(
                                facts.paymentId(),
                                "001/000001",
                                date,
                                T0.plusSeconds(2)
                        )
                );

                // Replay in a separate transaction to verify idempotency.
                transactionTemplate.executeWithoutResult(status ->
                        repository.enrichCompletedBankingOutcome(
                                facts.paymentId(),
                                "001/000001",
                                date,
                                T0.plusSeconds(2)
                        )
                );
                var after = repository.findByPaymentId(facts.paymentId()).orElseThrow();
                assertEquals(frozen.snapshotId(), after.snapshotId());
                assertEquals(frozen.entries().size(), after.entries().size());
                assertEquals("000001", after.bankingDetails().bankEventNumber());
                assertEquals(date, after.bankingDetails().accountingDate());
                for (int i = 0; i < frozen.entries().size(); i++) {
                    var expected = frozen.entries().get(i);
                    var actual = after.entries().get(i);
                    assertEquals(expected.entrySnapshotId(), actual.entrySnapshotId());
                    assertEquals(expected.sequence(), actual.sequence());
                    assertEquals(expected.accountReference(), actual.accountReference());
                    assertEquals(expected.direction(), actual.direction());
                    assertEquals(expected.amount(), actual.amount());
                    assertEquals(date, actual.bankingDetails().dco());
                }
            }
        }
    }

    @Test
    void sharedLiaisonNumberResolvesBankKeysAndPersistsInterAgencyEntriesWithoutReshaping() {
        var institution = FinancialInstitutionCode.of("LRB");
        var debtor = FinancialAccountReference.parse("00004-000111-01");
        var cut = FinancialAccountReference.parse("00001-000222-01");
        var principal = Money.of(new BigDecimal("1000"), "XAF");
        var config = java.util.Map.of(
                "FIN.LRB.XAF.OP.001.COMMISSION_MODE", "NONE",
                "FIN.LRB.XAF.BANK_DEV", "001",
                "FIN.LRB.XAF.LIAISON_ACCOUNT", "000999");
        var bank = new FinancialAccountVerificationAdapter(institution, (age, ncp, correlation) ->
                new TreasuryAccountLookupResponse("SUCCESS", null,
                        new TreasuryAccountLookupResponse.TreasuryBankAccount(
                                ncp, age, "001", null, "000999".equals(ncp) ? age.substring(3) : "01",
                                null, null, null, null, null, null, null, null, null, null)), config::get);
        var resolver = new PaymentFinancialParameterResolutionService(config::get, bank);
        var params = resolver.resolve(institution, "001", principal, debtor, cut, CorrelationId.of("fes-liaison-it"));
        var facts = new PaymentFinancialSnapshotGenerationService.PaymentFacts(
                new PaymentId(PAYMENT_ID), PublicPaymentReference.of("PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV"),
                institution, "001", principal, debtor, cut);
        var frozen = new PaymentFinancialSnapshotGenerationService(UUID::randomUUID)
                .generate(facts, params, "TECH", T0).snapshot();

        repository.save(frozen);
        var before = repository.findByPaymentId(facts.paymentId()).orElseThrow();
        assertTrue(before.sameSnapshot(frozen));
        assertEquals(java.util.List.of("00004-000111-01", "00004-000999-04",
                        "00001-000999-01", "00001-000222-01"),
                before.entries().stream().map(e -> e.accountReference()).toList());
        assertEquals(java.util.List.of(FinancialEntryDirection.DEBIT, FinancialEntryDirection.CREDIT,
                        FinancialEntryDirection.DEBIT, FinancialEntryDirection.CREDIT),
                before.entries().stream().map(e -> e.direction()).toList());
        assertTrue(before.entries().stream().allMatch(e -> e.amount().equals(principal)));

        var date = java.time.LocalDate.of(2026, 9, 6);
        var tx = new TransactionTemplate(transactionManager);
        for (int i = 0; i < 2; i++) {
            tx.executeWithoutResult(status -> repository.enrichCompletedBankingOutcome(
                    facts.paymentId(), "001/000001", date, T0.plusSeconds(2)));
        }
        var after = repository.findByPaymentId(facts.paymentId()).orElseThrow();
        assertEquals(before.snapshotId(), after.snapshotId());
        assertEquals(before.entries().size(), after.entries().size());
        for (int i = 0; i < before.entries().size(); i++) {
            var expected = before.entries().get(i);
            var actual = after.entries().get(i);
            assertEquals(expected.entrySnapshotId(), actual.entrySnapshotId());
            assertEquals(expected.sequence(), actual.sequence());
            assertEquals(expected.accountReference(), actual.accountReference());
            assertEquals(expected.direction(), actual.direction());
            assertEquals(expected.amount(), actual.amount());
            assertEquals(date, actual.bankingDetails().dco());
        }
    }

    private static com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.Allocation allocation(
            com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.Flow flow, Money amount,
            int index, boolean interAgency) {
        var branch = interAgency ? "0000" + (index + 2) : "00001";
        var destination = com.sixpay.payment.domain.model.financial.FinancialAccountReference.parse(branch + "-00022" + index + "-01");
        var liaison = interAgency ? java.util.Optional.of(new com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.LiaisonPair(
                com.sixpay.payment.domain.model.financial.FinancialAccountReference.parse("00001-000999-01"),
                com.sixpay.payment.domain.model.financial.FinancialAccountReference.parse(branch + "-000999-01")))
                : java.util.Optional.<com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.LiaisonPair>empty();
        return new com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.Allocation(flow, amount, destination, liaison);
    }

    @Test
    void refusesDraftPersistence() {
        PaymentFinancialEventSnapshot snapshot =
                draft("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
        assertThrows(
                PaymentPersistenceException.class,
                () -> repository.save(snapshot)
        );
    }

    @Test
    void refusesDifferentSecondSnapshotForSamePayment() {
        repository.save(
                finalizedSnapshot(
                        "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
                )
        );

        assertThrows(
                PaymentPersistenceException.class,
                () -> repository.save(
                        finalizedSnapshot(
                                "cccccccc-cccc-4ccc-8ccc-cccccccccccc"
                        )
                )
        );
    }

    private static PaymentFinancialEventSnapshot
    finalizedSnapshot(String snapshotId) {
        PaymentFinancialEventSnapshot snapshot =
                draft(snapshotId);

        snapshot.addEntry(
                new PaymentFinancialEntrySnapshot(
                        UUID.fromString(
                                "11111111-1111-4111-8111-111111111111"
                        ),
                        1,
                        FinancialEntryDirection.DEBIT,
                        "00001-12345678901-42",
                        Money.of(
                                new BigDecimal("1000.00"),
                                "XAF"
                        ),
                        T0
                )
        );
        snapshot.addEntry(
                new PaymentFinancialEntrySnapshot(
                        UUID.fromString(
                                "22222222-2222-4222-8222-222222222222"
                        ),
                        2,
                        FinancialEntryDirection.CREDIT,
                        "00001-98765432109-17",
                        Money.of(
                                new BigDecimal("1000.00"),
                                "XAF"
                        ),
                        T0
                )
        );
        snapshot.finalizeAt(
                T0.plusSeconds(1)
        );

        return snapshot;
    }

    private static PaymentFinancialEventSnapshot draft(
            String snapshotId
    ) {
        return PaymentFinancialEventSnapshot.draft(
                UUID.fromString(snapshotId),
                new PaymentId(PAYMENT_ID),
                PublicPaymentReference.of(
                        "PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV"
                ),
                FinancialInstitutionCode.of("LRB"),
                "00001-12345678901-42",
                "00001-98765432109-17",
                Money.of(
                        new BigDecimal("1000.00"),
                        "XAF"
                ),
                PaymentFinancialEventSnapshot.MULTI_ENTRY_VERSION,
                T0
        );
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({
            DataSourceAutoConfiguration.class,
            JdbcTemplateAutoConfiguration.class,
            HibernateJpaAutoConfiguration.class,
            FlywayAutoConfiguration.class
    })
    @EntityScan(
            basePackageClasses = {
                    PaymentFinancialEventSnapshotJpaEntity.class
            }
    )
    @EnableJpaRepositories(
            basePackageClasses = {
                    PaymentFinancialEventSnapshotSpringDataRepository.class
            }
    )
    static class TestApplication {

        @Bean
        PaymentFinancialSnapshotPersistenceMapper
        paymentFinancialSnapshotPersistenceMapper() {
            return new PaymentFinancialSnapshotPersistenceMapper();
        }

        @Bean
        PaymentFinancialSnapshotRepository
        paymentFinancialSnapshotRepository(
                PaymentFinancialEventSnapshotSpringDataRepository
                        repository,
                PaymentFinancialSnapshotPersistenceMapper mapper,
                PaymentFinancialEntrySnapshotSpringDataRepository entryRepository
        ) {
            return new PaymentFinancialSnapshotPersistenceAdapter(
                    repository,
                    mapper, entryRepository
            );
        }
    }
}
