package com.sixpay.administration.infrastructure.persistence;

import com.sixpay.administration.application.port.output.M2mSecretRotationOperationPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Each claim and state change commits before external side effects. */
public final class JdbcM2mSecretRotationOperationAdapter implements M2mSecretRotationOperationPort {
    private final JdbcTemplate jdbc;
    public JdbcM2mSecretRotationOperationAdapter(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean reserve(String client, String partner, String correlation, String actor) {
        return jdbc.update("""
                INSERT INTO administration_m2m_secret_rotations
                  (client_id, partner_identifier, correlation_id, actor_subject, status)
                VALUES (?, ?, ?, ?, 'STARTED') ON CONFLICT DO NOTHING
                """, client, partner, correlation, actor) == 1;
    }

    @Override @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void transition(String client, String correlation, String from, String to) {
        if (jdbc.update("""
                UPDATE administration_m2m_secret_rotations SET status=?, updated_at=now()
                WHERE client_id=? AND correlation_id=? AND status=?
                """, to, client, correlation, from) != 1) {
            throw new IllegalStateException("M2M rotation state transition conflict");
        }
    }

    @Override public Operation load(String client, String correlation) {
        var rows = jdbc.query("""
                SELECT client_id, partner_identifier, correlation_id, status
                FROM administration_m2m_secret_rotations WHERE client_id=? AND correlation_id=?
                """, (rs, row) -> new Operation(rs.getString(1), rs.getString(2),
                rs.getString(3), rs.getString(4)), client, correlation);
        if (rows.size() != 1) throw new IllegalStateException("M2M rotation operation missing");
        return rows.get(0);
    }
}
