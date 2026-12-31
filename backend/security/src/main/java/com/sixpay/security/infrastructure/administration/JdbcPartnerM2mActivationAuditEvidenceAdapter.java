package com.sixpay.security.infrastructure.administration;

import com.sixpay.security.application.port.input.PartnerM2mActivationAuditEvidenceQuery;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.Objects;

/** Security-owned persistence; Administration must never query Security tables directly. */
public final class JdbcPartnerM2mActivationAuditEvidenceAdapter
        implements PartnerM2mActivationAuditEvidenceQuery {
    private final JdbcTemplate jdbc;

    public JdbcPartnerM2mActivationAuditEvidenceAdapter(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public boolean hasCommittedEnable(String client, String partner, String correlation, String actor) {
        Boolean verified = jdbc.queryForObject("""
            SELECT EXISTS (
                SELECT 1 FROM security_audit_events e
                WHERE e.machine_subject = ? AND e.partner_identifier = ?
                  AND e.correlation_id = ? AND e.actor_subject = ?
                  AND e.event_type = 'M2M_LINK_ENABLED' AND e.outcome = 'ENABLED'
                  AND NOT EXISTS (
                    SELECT 1 FROM security_audit_events d
                    WHERE d.machine_subject = e.machine_subject
                      AND d.event_type = 'M2M_LINK_DISABLED'
                      AND d.occurred_at >= e.occurred_at
                  )
            )
            """, Boolean.class, client, partner, correlation, actor);
        return Boolean.TRUE.equals(verified);
    }
}
