package com.sixpay.reporting.integration;

import com.sixpay.reporting.application.query.PaymentAuditFact;
import com.sixpay.reporting.application.query.TimelineCriteria;
import com.sixpay.reporting.application.service.PaymentAuditProjectionService;
import com.sixpay.reporting.domain.model.AuditEvidenceCategory;
import com.sixpay.reporting.infrastructure.persistence.JdbcPaymentAuditProjectionWriteAdapter;
import com.sixpay.reporting.infrastructure.query.PaymentAuditProjectionReadAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class PaymentAuditProjectionIT {
    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Test
    void projectsOnceAndPreservesNativeStateWithoutInventingContractState() throws Exception {
        try (var connection = postgres.createConnection("")) {
            ScriptUtils.executeSqlScript(connection,
                    new ClassPathResource("db/migration/V500__reporting_baseline.sql"));
            var jdbc = new NamedParameterJdbcTemplate(new SingleConnectionDataSource(connection, true));
            var service = new PaymentAuditProjectionService(new JdbcPaymentAuditProjectionWriteAdapter(jdbc));
            var reader = new PaymentAuditProjectionReadAdapter(jdbc);
            var id = UUID.randomUUID();
            var payment = UUID.randomUUID();
            var at = Instant.parse("2026-08-07T20:00:00Z");
            var fact = new PaymentAuditFact(id, payment, "PAY-0123456789ABCDEFGHJKMNPQRS",
                    "PaymentEndOfDayTrackingRequested", "POSTED_PENDING_TFJ", 12, 1,
                    UUID.randomUUID(), at, "REGIONAL");
            assertThat(reader.paymentExists(payment)).isFalse();
            service.project(fact);
            service.project(fact);
            var entries = reader.timeline(new TimelineCriteria(payment, AuditEvidenceCategory.TFJ,
                    null, null, 10, at.plusSeconds(1), null)).items();
            assertThat(entries).hasSize(1);
            assertThat(entries.getFirst().timelineEntryId()).isEqualTo(id);
            assertThat(entries.getFirst().toState()).isNull();
            assertThat(entries.getFirst().metadata()).containsEntry("paymentStatus", "POSTED_PENDING_TFJ");
            var audit = reader.findById(id).orElseThrow();
            assertThat(audit.actor().actorId()).isEqualTo("payment-audit");
            assertThat(audit.integrityEvidence().value()).isEqualTo("payment_audit:" + id);
            assertThat(audit.afterState()).isNull();
            assertThat(audit.metadata()).containsEntry("paymentStatus", "POSTED_PENDING_TFJ");
        }
    }
}
