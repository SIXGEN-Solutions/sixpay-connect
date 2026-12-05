package com.sixpay.administration.infrastructure.persistence;

import com.sixpay.administration.application.port.output.M2mActivationOperationPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Each state transition commits independently of remote provider operations. */
public final class JdbcM2mActivationOperationAdapter implements M2mActivationOperationPort {
    private final JdbcTemplate jdbc;
    public JdbcM2mActivationOperationAdapter(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean reserve(String client, String partner, String correlation, String actor) {
        return jdbc.update("""
            INSERT INTO administration_m2m_activation_operations
                (client_id, partner_identifier, correlation_id, actor_subject, status)
            VALUES (?, ?, ?, ?, 'STARTED') ON CONFLICT DO NOTHING
            """, client, partner, correlation, actor) == 1;
    }

    @Override
    public Operation load(String client) {
        var rows = jdbc.query("""
            SELECT client_id, partner_identifier, correlation_id, actor_subject, status
            FROM administration_m2m_activation_operations WHERE client_id = ?
            """, (rs, row) -> new Operation(rs.getString(1), rs.getString(2),
                    rs.getString(3), rs.getString(4), rs.getString(5)), client);
        if (rows.size() != 1) throw new IllegalStateException("M2M activation operation missing");
        return rows.get(0);
    }

    @Override @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean claimRecovery(String client, String partner, String correlation, String expected, String actor) {
        if (!java.util.Set.of("UNKNOWN", "REMOTE_IN_FLIGHT", "SECURITY_IN_FLIGHT").contains(expected)) {
            throw new IllegalArgumentException("Recovery status not approved");
        }
        return jdbc.update("""
            UPDATE administration_m2m_activation_operations
            SET status = 'RECOVERY_IN_FLIGHT', updated_at = now(),
                recovery_actor_subject = ?, recovery_started_at = now()
            WHERE client_id = ? AND partner_identifier = ? AND correlation_id = ? AND status = ?
            """, actor, client, partner, correlation, expected) == 1;
    }

    @Override @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void transition(String client, String correlation, String expected, String next) {
        int updated = jdbc.update("""
            UPDATE administration_m2m_activation_operations
            SET status = ?, updated_at = now()
            WHERE client_id = ? AND correlation_id = ? AND status = ?
            """, next, client, correlation, expected);
        if (updated != 1) throw new IllegalStateException("M2M activation operation transition conflict");
    }
}
