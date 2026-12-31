package com.sixpay.reporting.infrastructure.persistence;

import com.sixpay.reporting.application.port.output.PaymentAuditProjectionWritePort;
import com.sixpay.reporting.application.query.PaymentAuditFact;
import com.sixpay.reporting.domain.model.AuditEvidenceCategory;
import com.sixpay.reporting.domain.model.TimelineResult;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.Objects;

/** Appends a reference to the native append-only fact, not a reconstructed actor or bank proof. */
@Repository
public class JdbcPaymentAuditProjectionWriteAdapter implements PaymentAuditProjectionWritePort {
    private final NamedParameterJdbcTemplate jdbc;

    public JdbcPaymentAuditProjectionWriteAdapter(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public void append(PaymentAuditFact fact, AuditEvidenceCategory category, TimelineResult result) {
        jdbc.update("""
                INSERT INTO reporting_payment_audit_evidence (
                    evidence_id, timeline_visible, audit_visible, payment_id, payment_reference,
                    category, event_type, timeline_result, actor_type, actor_id, action,
                    target_type, target_id, audit_result, reason_code, correlation_id, source_system,
                    after_state, aggregate_version, integrity_scheme, integrity_value, occurred_at,
                    financial_institution_code
                ) VALUES (
                    :id, TRUE, TRUE, :paymentId, :reference,
                    :category, :eventType, :result, 'SYSTEM', 'payment-audit', 'PAYMENT_EVENT_RECORDED',
                    'PAYMENT', :targetId, 'SUCCESS', :eventType, :correlation, 'SIXPAY',
                    :state, :version, 'WORM_REFERENCE', :integrityReference, :occurredAt, :institution
                ) ON CONFLICT (evidence_id) DO NOTHING
                """, new MapSqlParameterSource()
                .addValue("id", fact.evidenceId())
                .addValue("paymentId", fact.paymentId())
                .addValue("reference", fact.paymentReference())
                .addValue("category", category.name())
                .addValue("result", result.name())
                .addValue("eventType", fact.eventType())
                .addValue("targetId", fact.paymentId().toString())
                .addValue("correlation", fact.correlationId())
                .addValue("state", fact.paymentStatus())
                .addValue("version", fact.aggregateVersion())
                .addValue("integrityReference", "payment_audit:" + fact.evidenceId())
                .addValue("occurredAt", Timestamp.from(fact.occurredAt()))
                .addValue("institution", fact.financialInstitutionCode()));
    }
}
