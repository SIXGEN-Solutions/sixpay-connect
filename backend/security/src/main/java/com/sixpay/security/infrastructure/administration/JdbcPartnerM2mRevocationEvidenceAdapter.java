package com.sixpay.security.infrastructure.administration;

import com.sixpay.security.application.port.output.PartnerM2mRevocationEvidencePort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.Objects;

public final class JdbcPartnerM2mRevocationEvidenceAdapter implements PartnerM2mRevocationEvidencePort {
    private final JdbcTemplate jdbc;

    public JdbcPartnerM2mRevocationEvidenceAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public boolean hasEvidence(String client, String partner, String correlation, String originalActor) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1 FROM security_partner_machine_identities m
                WHERE m.machine_subject = ? AND m.partner_identifier = ?
                  AND m.enabled = false AND m.emergency_revoked = true
                  AND NOT EXISTS (SELECT 1 FROM security_m2m_entitlement_operations o
                      WHERE o.machine_identity_id = m.id AND o.projection_status <> 'CONFIRMED')
                  AND NOT EXISTS (SELECT 1 FROM security_m2m_entitlement_policies p
                      WHERE p.machine_identity_id = m.id AND p.projection_status <> 'CONFIRMED')
                  AND NOT EXISTS (SELECT 1 FROM security_audit_events r
                      WHERE r.machine_subject = m.machine_subject
                        AND r.event_type = 'M2M_REVOCATION_RECONCILED')
                  AND EXISTS (SELECT 1 FROM security_audit_events e
                      WHERE e.machine_subject = m.machine_subject
                        AND e.partner_identifier = m.partner_identifier
                        AND e.correlation_id = ? AND e.actor_subject = ?
                        AND e.event_type = 'M2M_LINK_DISABLED' AND e.outcome = 'REVOKED'
                        AND e.provider = 'SIXPAY' AND e.occurred_at >= m.created_at
                        AND NOT EXISTS (SELECT 1 FROM security_audit_events a
                            WHERE a.machine_subject = e.machine_subject AND a.id <> e.id
                              AND a.correlation_id = e.correlation_id
                              AND a.event_type IN ('M2M_LINK_CREATED','M2M_LINK_ENABLED','M2M_LINK_DISABLED'))
                        AND NOT EXISTS (SELECT 1 FROM security_audit_events d
                            WHERE d.machine_subject = e.machine_subject
                              AND d.occurred_at >= e.occurred_at AND d.id <> e.id
                              AND (d.event_type IN ('M2M_LINK_CREATED','M2M_LINK_ENABLED','M2M_REVOCATION_RECONCILED')
                                OR (d.event_type = 'M2M_LINK_DISABLED' AND
                                  (d.outcome IS DISTINCT FROM 'DISABLED'
                                   OR d.partner_identifier IS DISTINCT FROM e.partner_identifier)))))
            )
            """, Boolean.class, client, partner, correlation, originalActor));
    }

    @Override
    public boolean lockAndVerify(String client, String partner, String correlation, String originalActor) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Writable reconciliation transaction required");
        }
        // Lock only Security-owned identity. Entitlement mutation also serializes on this identity.
        var locked = jdbc.query("""
            SELECT id FROM security_partner_machine_identities
            WHERE machine_subject = ? AND partner_identifier = ? FOR UPDATE
            """, (rs, row) -> rs.getObject(1), client, partner);
        return locked.size() == 1 && hasEvidence(client, partner, correlation, originalActor);
    }
}
