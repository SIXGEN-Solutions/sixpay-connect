package com.sixpay.administration.infrastructure.persistence;

import com.sixpay.administration.application.port.output.M2mRevocationRecoveryCoordinationPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.Optional;
import java.util.UUID;

public class JdbcM2mLifecycleCoordinationAdapter implements M2mRevocationRecoveryCoordinationPort {
    private final JdbcTemplate jdbc;
    public JdbcM2mLifecycleCoordinationAdapter(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new IllegalStateException("Writable coordination transaction required");
    }
    @Override public Client lockOrCreate(String client, String partner) {
        requireTransaction();
        jdbc.update("""
            INSERT INTO administration_m2m_lifecycle_clients(client_id, partner_identifier)
            VALUES (?, ?) ON CONFLICT DO NOTHING
            """, client, partner);
        return jdbc.queryForObject("""
            SELECT partner_identifier, revocation_reserved FROM administration_m2m_lifecycle_clients
            WHERE client_id=? FOR UPDATE
            """, (rs, row) -> new Client(rs.getString(1), rs.getBoolean(2)), client);
    }
    @Override public Optional<Client> lockExisting(String client) {
        requireTransaction();
        return jdbc.query("""
            SELECT partner_identifier, revocation_reserved FROM administration_m2m_lifecycle_clients
            WHERE client_id=? FOR UPDATE
            """, (rs, row) -> new Client(rs.getString(1), rs.getBoolean(2)), client).stream().findFirst();
    }
    @Override public Optional<Revocation> lockRevocation(String client) {
        requireTransaction();
        return jdbc.query("""
            SELECT client_id, partner_identifier, correlation_id, actor_subject, status
            FROM administration_m2m_emergency_revocations WHERE client_id=? FOR UPDATE
            """, (rs, row) -> new Revocation(rs.getString(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5)), client).stream().findFirst();
    }
    @Override public boolean hasUnfinishedLegacyOrdinary(String client) {
        requireTransaction();
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM administration_m2m_activation_operations WHERE client_id=? AND status<>'COMPLETED')
                OR EXISTS (SELECT 1 FROM administration_m2m_secret_rotations WHERE client_id=? AND status<>'COMPLETED')
            """, Boolean.class, client, client));
    }
    /** TX2 only; caller holds D12 client and specialized journal locks. Never REQUIRES_NEW. */
    @Override public boolean completeSpecializedRevocation(Operation op) {
        requireTransaction();
        if (op.kind() != Kind.REVOCATION || op.state() != State.RECOVERY_IN_FLIGHT
                || op.version() < 1 || op.version() == Long.MAX_VALUE) return false;
        return jdbc.update("""
            UPDATE administration_m2m_emergency_revocations r SET status='COMPLETED', updated_at=now()
            WHERE r.client_id=? AND r.partner_identifier=? AND r.correlation_id=?
              AND r.actor_subject=? AND r.status='REMOTE_IN_FLIGHT'
              AND EXISTS (SELECT 1 FROM administration_m2m_lifecycle_operations o
                  JOIN administration_m2m_lifecycle_clients c ON c.client_id=o.client_id
                    AND c.partner_identifier=o.partner_identifier
                  WHERE o.operation_id=? AND o.client_id=r.client_id AND o.partner_identifier=r.partner_identifier
                    AND o.correlation_id=r.correlation_id AND o.actor_subject=r.actor_subject
                    AND o.operation_type='REVOCATION' AND o.status='RECOVERY_IN_FLIGHT'
                    AND o.version=? AND c.revocation_reserved=true)
            """, op.client(), op.partner(), op.correlation(), op.actor(), op.id(), op.version()) == 1;
    }
    @Override public boolean insert(Operation op) {
        requireTransaction();
        return jdbc.update("""
            INSERT INTO administration_m2m_lifecycle_operations
            (operation_id, client_id, partner_identifier, correlation_id, actor_subject, operation_type, status, version)
            VALUES (?, ?, ?, ?, ?, ?, 'RESERVED', 0) ON CONFLICT DO NOTHING
            """, op.id(), op.client(), op.partner(), op.correlation(), op.actor(), op.kind().name()) == 1;
    }
    @Override public boolean reserveRevocation(String client) {
        requireTransaction();
        return jdbc.update("""
            UPDATE administration_m2m_lifecycle_clients SET revocation_reserved=true
            WHERE client_id=? AND revocation_reserved=false
            """, client) == 1;
    }
    @Override public Optional<Operation> find(UUID id) {
        return jdbc.query("""
            SELECT operation_id, client_id, partner_identifier, correlation_id, actor_subject, operation_type, status, version
            FROM administration_m2m_lifecycle_operations WHERE operation_id=?
            """, (rs, row) -> new Operation(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
            rs.getString(4), rs.getString(5), Kind.valueOf(rs.getString(6)), State.valueOf(rs.getString(7)), rs.getLong(8)), id)
            .stream().findFirst();
    }
    @Override public Optional<Operation> find(String client, String correlation) {
        return jdbc.query("""
            SELECT operation_id, client_id, partner_identifier, correlation_id, actor_subject, operation_type, status, version
            FROM administration_m2m_lifecycle_operations WHERE client_id=? AND correlation_id=?
            """, (rs, row) -> new Operation(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
            rs.getString(4), rs.getString(5), Kind.valueOf(rs.getString(6)), State.valueOf(rs.getString(7)), rs.getLong(8)),
            client, correlation).stream().findFirst();
    }
    @Override public boolean hasLegacyBlocker(String client) {
        requireTransaction();
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM administration_m2m_activation_operations WHERE client_id=? AND status<>'COMPLETED')
                OR EXISTS (SELECT 1 FROM administration_m2m_secret_rotations WHERE client_id=? AND status<>'COMPLETED')
                OR EXISTS (SELECT 1 FROM administration_m2m_emergency_revocations WHERE client_id=?)
            """, Boolean.class, client, client, client));
    }
    @Override public boolean hasUnfinishedOrdinary(String client) {
        requireTransaction();
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM administration_m2m_lifecycle_operations
                WHERE client_id=? AND operation_type<>'REVOCATION' AND status<>'COMPLETED')
            """, Boolean.class, client));
    }
    @Override public boolean transition(Operation op, State next) {
        requireTransaction();
        return jdbc.update("""
            UPDATE administration_m2m_lifecycle_operations SET status=?, version=version+1, updated_at=now()
            WHERE operation_id=? AND client_id=? AND partner_identifier=? AND version=? AND status=?
            """, next.name(), op.id(), op.client(), op.partner(), op.version(), op.state().name()) == 1;
    }
}
