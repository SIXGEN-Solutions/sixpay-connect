package com.sixpay.payment.infrastructure.query;

import com.sixpay.payment.application.port.output.customer.PaymentCustomerSubscriptionPort;
import com.sixpay.payment.application.query.PaymentSearchSort;
import com.sixpay.payment.application.query.SearchPaymentProjectionsQuery;
import com.sixpay.payment.application.security.PaymentVisibilityScope;
import com.sixpay.payment.configuration.PaymentModuleConfiguration;
import com.sixpay.payment.domain.model.PaymentId;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authentication.CurrentUserProvider;
import com.sixpay.payment.support.PaymentAuthorizationRuntimeTestConfiguration;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = PaymentProjectionAdaptersIT.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE
)
@ActiveProfiles("test")
@Testcontainers
class PaymentProjectionAdaptersIT {

    @Container
    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(
                    DockerImageName.parse(
                            "postgres:15-alpine"
                    )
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
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PaymentProjectionReadAdapter readAdapter;

    @Autowired
    private PaymentObjectAccessAdapter accessAdapter;

    @Test
    void searchesDetailsAndPaginatesWithoutLoadingAggregate() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        insertPayment(
                first,
                "PAY-00000000000000000000000001",
                "TP-REQ-001",
                Instant.parse("2026-08-01T10:00:00Z")
        );
        insertPayment(
                second,
                "PAY-00000000000000000000000002",
                "TP-REQ-002",
                Instant.parse("2026-08-01T11:00:00Z")
        );

        var firstPage = readAdapter.search(
                query(null, 1),
                new PaymentVisibilityScope.Internal()
        );

        assertThat(firstPage.items()).hasSize(1);
        assertThat(firstPage.hasMore()).isTrue();
        assertThat(firstPage.nextCursor()).isNotBlank();
        assertThat(firstPage.items().getFirst()
                .tresorPayRequestId())
                .isEqualTo("TP-REQ-002");

        var secondPage = readAdapter.search(
                query(firstPage.nextCursor(), 1),
                new PaymentVisibilityScope.Internal()
        );

        assertThat(secondPage.items()).hasSize(1);
        assertThat(secondPage.hasMore()).isFalse();
        assertThat(secondPage.items().getFirst()
                .tresorPayRequestId())
                .isEqualTo("TP-REQ-001");

        var detail = readAdapter.findById(
                new PaymentId(first)
        ).orElseThrow();

        assertThat(detail.summary().debtorAccount()
                .maskedValue())
                .isEqualTo("MASKED-1234");
        assertThat(detail.bankingVerification()
                .outcome())
                .isEqualTo("VERIFIED");
        assertThat(detail.posting().outcome())
                .isEqualTo("COMPLETED");
        assertThat(detail.tfj().status())
                .isEqualTo("INTEGRATED");
        assertThat(detail.notifications()).isEmpty();
        assertThat(detail.financialDetails()).isNull();

        // Add persisted authorization facts to a payment; do not query live tariffs.
        UUID snapshotId = UUID.randomUUID();
        jdbcTemplate.update("""
                UPDATE payments
                   SET state_payload = jsonb_set(state_payload, '{financialAuthorization}',
                    jsonb_build_object(
                      'snapshotId', CAST(? AS text),
                      'principal', jsonb_build_object('amount', 1000, 'currency', 'XAF'),
                      'commission', jsonb_build_object('amount', 100, 'currency', 'XAF'),
                      'tax', jsonb_build_object('amount', 20, 'currency', 'XAF'),
                      'total', jsonb_build_object('amount', 1120, 'currency', 'XAF'),
                      'commissionMode', 'FIXED', 'commissionValue', 100, 'taxRate', 20,
                      'treasury', jsonb_build_object('accountToken', '001-123456789-01')
                    ))
                 WHERE payment_id = ?
                """, snapshotId.toString(), first);
        var enriched = readAdapter.findById(new PaymentId(first)).orElseThrow();
        assertThat(enriched.summary().amount().amount()).isEqualByComparingTo("1000");
        var financial = enriched.financialDetails();
        assertThat(financial.snapshotId()).isEqualTo(snapshotId);
        assertThat(financial.principal().amount()).isEqualByComparingTo("1000");
        assertThat(financial.commission().amount()).isEqualByComparingTo("100");
        assertThat(financial.tax().amount()).isEqualByComparingTo("20");
        assertThat(financial.total().amount()).isEqualByComparingTo("1120");
        assertThat(financial.total().currency()).isEqualTo("XAF");
        assertThat(financial.commissionMode()).isEqualTo("FIXED");
        assertThat(financial.commissionValue()).isEqualByComparingTo("100");
        assertThat(financial.taxRate()).isEqualByComparingTo("20");
        var response = new com.sixpay.payment.api.PaymentApiMapper().toResponse(enriched);
        assertThat(response.financialDetails().total().amount()).isEqualByComparingTo("1120");
        assertThat(response.financialDetails().snapshotId()).isEqualTo(snapshotId);
        assertThat(readAdapter.findById(new PaymentId(second)).orElseThrow().financialDetails()).isNull();

        assertThat(financial.ledger()).isNull(); // historical authorization without a matching journal

        // Frozen principal inter-agency + commission and tax intra-agency: six rows, not a fixed count.
        var timestamp = java.time.OffsetDateTime.parse("2026-08-01T10:00:00Z");
        jdbcTemplate.update("""
                INSERT INTO payment_financial_event_snapshots (
                    snapshot_id, payment_id, public_payment_reference, financial_institution_code,
                    debtor_account_reference, creditor_account_reference, requested_amount, requested_currency,
                    snapshot_version, snapshot_status, created_at, finalized_at, operation_code, origin_branch
                ) VALUES (?, ?, 'PAY-00000000000000000000000001', 'SIXPAY_BANK',
                    '00001-123456789-01', '00002-987654321-02', 1000, 'XAF',
                    'v2', 'FINALIZED', ?, ?, '787', '00001')
                """, snapshotId, first, timestamp, timestamp);
        String[] directions = {"DEBIT", "CREDIT", "DEBIT", "CREDIT", "CREDIT", "CREDIT"};
        int[] amounts = {1120, 1000, 1000, 1000, 100, 20};
        // Insert in reverse order to check stable sequence.
        for (int i = directions.length - 1; i >= 0; i--) {
            String agency = i == 2 || i == 3 ? "00002" : "00001";
            jdbcTemplate.update("""
                    INSERT INTO payment_financial_entry_snapshots (
                        entry_snapshot_id, event_snapshot_id, entry_sequence, direction, account_reference,
                        amount, currency, created_at, bkmvti_age)
                    VALUES (?, ?, ?, ?, ?, ?, 'XAF', ?, ?)
                    """, UUID.randomUUID(), snapshotId, i + 1, directions[i],
                    agency + "-123456789-01", amounts[i], timestamp, agency);
        }
        var frozen = readAdapter.findById(new PaymentId(first)).orElseThrow().financialDetails().ledger();
        assertThat(frozen.snapshotVersion()).isEqualTo("v2");
        assertThat(frozen.bankEventNumber()).isNull();
        assertThat(frozen.accountingDate()).isNull();
        assertThat(frozen.entries()).hasSize(6);
        assertThat(frozen.entries().stream().map(e -> e.sequence()).toList()).containsExactly(1, 2, 3, 4, 5, 6);
        assertThat(frozen.entries().getFirst().maskedAccount()).isEqualTo("00001-****6789-**");
        assertThat(frozen.entries()).allSatisfy(entry -> assertThat(entry.accountReference()).isNull());
        var authorized = readAdapter.findById(new PaymentId(first), true).orElseThrow();
        var authorizedLedger = new com.sixpay.payment.api.PaymentApiMapper().toResponse(authorized)
                .financialDetails().ledger();
        assertThat(authorizedLedger.entries().getFirst().accountReference()).isEqualTo("00001-123456789-01");
        assertThat(authorizedLedger.entries().get(2).accountReference()).isEqualTo("00002-123456789-01");
        assertThat(authorizedLedger.entries().getFirst().toString()).doesNotContain("00001-123456789-01");
        assertThat(authorizedLedger.entries()).hasSize(6);
        assertThat(frozen.entries().get(2).agency()).isEqualTo("00002");
        assertThat(frozen.debitTotal().amount()).isEqualByComparingTo("2120");
        assertThat(frozen.creditTotal().amount()).isEqualByComparingTo("2120");

        // Simulate only the existing persisted bank enrichment, not a re-generation.
        jdbcTemplate.update("""
                UPDATE payment_financial_event_snapshots
                   SET bank_event_number = '000012', accounting_date = DATE '2026-10-19',
                       operation_date = DATE '2026-12-27'
                 WHERE snapshot_id = ?
                """, snapshotId);
        var after = readAdapter.findById(new PaymentId(first)).orElseThrow();
        var posted = after.financialDetails().ledger();
        assertThat(posted.entries()).isEqualTo(frozen.entries());
        assertThat(posted.bankEventNumber()).isEqualTo("000012");
        assertThat(posted.accountingDate()).isEqualTo(java.time.LocalDate.parse("2026-10-19"));
        assertThat(posted.operationDate()).isEqualTo(java.time.LocalDate.parse("2026-12-27"));
        var apiLedger = new com.sixpay.payment.api.PaymentApiMapper().toResponse(after).financialDetails().ledger();
        assertThat(apiLedger.entries()).hasSize(6);
        assertThat(apiLedger.entries().getFirst().maskedAccount()).isEqualTo("00001-****6789-**");
        assertThat(apiLedger.debitTotal().amount()).isEqualByComparingTo("2120");
        assertThat(readAdapter.findById(new PaymentId(second)).orElseThrow().financialDetails()).isNull();

        // Even a state payload referencing another payment's snapshot must not disclose its journal.
        jdbcTemplate.update("""
                UPDATE payments SET state_payload = jsonb_set(state_payload, '{financialAuthorization}',
                    (SELECT state_payload -> 'financialAuthorization' FROM payments WHERE payment_id = ?))
                 WHERE payment_id = ?
                """, first, second);
        assertThat(readAdapter.findById(new PaymentId(second)).orElseThrow().financialDetails().ledger()).isNull();
        assertThat(readAdapter.findById(new PaymentId(second), true).orElseThrow().financialDetails().ledger()).isNull();

        var descriptor = accessAdapter
                .findAccessDescriptor(
                        new PaymentId(first)
                )
                .orElseThrow();

        assertThat(descriptor.partnerSubjectOptional())
                .isEmpty();
    }

    @Test
    void partnerSearchIsFailClosed() {
        var page = readAdapter.search(
                query(null, 50),
                new PaymentVisibilityScope.Partner(
                        "partner-subject"
                )
        );

        assertThat(page.items()).isEmpty();
        assertThat(page.hasMore()).isFalse();
    }

    private SearchPaymentProjectionsQuery query(
            String cursor,
            int size
    ) {
        return new SearchPaymentProjectionsQuery(
                cursor,
                size,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                PaymentSearchSort.CREATED_AT_DESC
        );
    }

    private void insertPayment(
            UUID paymentId,
            String publicReference,
            String externalReference,
            Instant receivedAt
    ) {
        UUID correlationId = UUID.randomUUID();

        jdbcTemplate.update(
                """
                INSERT INTO payments (
                    payment_id,
                    public_payment_reference,
                    payment_source,
                    external_payment_reference,
                    external_subscription_reference,
                    financial_institution_code,
                    requested_amount,
                    requested_currency,
                    status,
                    business_version,
                    received_at,
                    updated_at,
                    finalized_at,
                    state_payload,
                    persistence_version
                ) VALUES (
                    ?,
                    ?,
                    'TRESOR_PAY',
                    ?,
                    ?,
                    'SIXPAY_BANK',
                    1000.00,
                    'XAF',
                    'TREASURY_INTEGRATED',
                    7,
                    ?,
                    ?,
                    ?,
                    ?::jsonb,
                    0
                )
                """,
                paymentId,
                publicReference,
                externalReference,
                "SUB-" + paymentId,
                receivedAt.atOffset(
                        java.time.ZoneOffset.UTC
                ),
                receivedAt.plusSeconds(5)
                        .atOffset(
                                java.time.ZoneOffset.UTC
                        ),
                receivedAt.plusSeconds(6)
                        .atOffset(
                                java.time.ZoneOffset.UTC
                        ),
                statePayload(correlationId)
        );
    }

    private String statePayload(UUID correlationId) {
        return """
                {
                  "schemaVersion": 1,
                  "requestIdentity": {
                    "correlationId": {
                      "value": "%s"
                    }
                  },
                  "debtorAccountReference": {
                    "bindingFingerprint":
                      "v1:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                    "maskedDisplay": "MASKED-1234"
                  },
                  "bankingVerificationEvidence": {
                    "verificationId": {
                      "value": "VERIFY-001"
                    },
                    "outcome": "VERIFIED",
                    "checks": [
                      {
                        "reasonCode": null
                      }
                    ],
                    "metadata": {
                      "observedAt":
                        "2026-08-01T10:00:01Z"
                    }
                  },
                  "bankPostingReference": {
                    "principalPostingReference":
                      "BANK-POST-001"
                  },
                  "paymentEventOutcomeEvidence": {
                    "outcome": "COMPLETED",
                    "observedAt":
                      "2026-08-01T10:00:02Z"
                  },
                  "endOfDayConfirmationEvidence": {
                    "tfjStatus": "INTEGRATED",
                    "businessDate": "2026-08-01",
                    "confirmedAt":
                      "2026-08-01T10:00:03Z"
                  },
                  "reversalEvidence": null,
                  "failure": null
                }
                """.formatted(correlationId);
    }

    @org.springframework.context.annotation.Import(PaymentAuthorizationRuntimeTestConfiguration.class)
    @SpringBootConfiguration
    @EnableAutoConfiguration
    @ImportAutoConfiguration(
            PaymentModuleConfiguration.class
    )
    static class TestApplication {

        @Bean
        CurrentUserProvider currentUserProvider() {
            return () ->
                    Optional.<AuthenticatedUser>empty();
        }

        @Bean
        PaymentCustomerSubscriptionPort paymentCustomerSubscriptionPort() {
            return Mockito.mock(PaymentCustomerSubscriptionPort.class);
        }
    }
}
