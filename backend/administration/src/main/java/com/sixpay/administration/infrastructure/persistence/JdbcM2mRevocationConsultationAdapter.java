package com.sixpay.administration.infrastructure.persistence;

import com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.Operation;
import com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.Page;
import com.sixpay.administration.application.port.output.M2mRevocationConsultationPort;
import org.springframework.jdbc.core.JdbcTemplate;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;

/** Read-only projection of Administration-owned tables. No locks or writes. */
public class JdbcM2mRevocationConsultationAdapter implements M2mRevocationConsultationPort {
    private static final String COLUMNS = """
        o.operation_id, o.client_id, o.partner_identifier, o.correlation_id,
        r.status AS revocation_status, o.status AS lifecycle_status, o.version, c.revocation_reserved
        """;
    private static final String SOURCE = """
        FROM administration_m2m_lifecycle_operations o
        JOIN administration_m2m_emergency_revocations r ON r.client_id=o.client_id
          AND r.partner_identifier=o.partner_identifier AND r.correlation_id=o.correlation_id
          AND r.actor_subject=o.actor_subject
        JOIN administration_m2m_lifecycle_clients c ON c.client_id=o.client_id
          AND c.partner_identifier=o.partner_identifier
        WHERE o.operation_type='REVOCATION'
        """;
    private final JdbcTemplate jdbc;
    public JdbcM2mRevocationConsultationAdapter(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override public Page list(String clientId, String partnerIdentifier, int page, int size) {
        var sql = new StringBuilder(SOURCE).append(" AND o.status IN ('UNRESOLVED','RECOVERY_IN_FLIGHT')");
        var args = new ArrayList<Object>();
        if (clientId != null) { sql.append(" AND o.client_id=?"); args.add(clientId); }
        if (partnerIdentifier != null) { sql.append(" AND o.partner_identifier=?"); args.add(partnerIdentifier); }
        long total = jdbc.queryForObject("SELECT count(*) " + sql, Long.class, args.toArray());
        args.add(size); args.add((long) page * size);
        var items = jdbc.query("SELECT " + COLUMNS + sql + " ORDER BY o.operation_id ASC LIMIT ? OFFSET ?",
                (rs, row) -> operation(rs), args.toArray());
        return new Page(java.util.List.copyOf(items), page, size, total, Math.toIntExact(total / size + (total % size == 0 ? 0 : 1)));
    }

    @Override public Optional<LocalFacts> find(UUID operationId) {
        return jdbc.query("SELECT " + COLUMNS + SOURCE
                + " AND o.status IN ('UNRESOLVED','RECOVERY_IN_FLIGHT','COMPLETED') AND o.operation_id=?",
                (rs, row) -> new LocalFacts(operation(rs), rs.getBoolean("revocation_reserved")), operationId)
                .stream().findFirst();
    }
    private static Operation operation(ResultSet rs) throws SQLException {
        return new Operation(rs.getObject("operation_id", UUID.class), rs.getString("client_id"),
                rs.getString("partner_identifier"), rs.getString("correlation_id"),
                rs.getString("revocation_status"), rs.getString("lifecycle_status"), rs.getLong("version"));
    }
}
