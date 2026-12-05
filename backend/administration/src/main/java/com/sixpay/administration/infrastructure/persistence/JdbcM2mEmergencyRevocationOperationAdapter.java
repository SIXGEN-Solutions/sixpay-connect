package com.sixpay.administration.infrastructure.persistence;

import com.sixpay.administration.application.port.output.M2mEmergencyRevocationOperationPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public final class JdbcM2mEmergencyRevocationOperationAdapter implements M2mEmergencyRevocationOperationPort {
    private final JdbcTemplate jdbc;
    public JdbcM2mEmergencyRevocationOperationAdapter(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean reserve(String client, String partner, String correlation, String actor) {
        return jdbc.update("""
            INSERT INTO administration_m2m_emergency_revocations
                (client_id, partner_identifier, correlation_id, actor_subject, status)
            VALUES (?, ?, ?, ?, 'STARTED') ON CONFLICT DO NOTHING
            """, client, partner, correlation, actor) == 1;
    }

    @Override @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void transition(String client, String correlation, String expected, String next) {
        int rows = jdbc.update("""
            UPDATE administration_m2m_emergency_revocations
            SET status = ?, updated_at = now()
            WHERE client_id = ? AND correlation_id = ? AND status = ?
            """, next, client, correlation, expected);
        if (rows != 1) throw new IllegalStateException("Emergency revocation state transition conflict");
    }

    @Override public boolean isReserved(String client) {
        Boolean result = jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM administration_m2m_emergency_revocations WHERE client_id = ?)
            """, Boolean.class, client);
        return Boolean.TRUE.equals(result);
    }
}
