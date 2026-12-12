package com.sixpay.security.infrastructure.authentication.machine;

import com.sixpay.security.application.exception.M2mEntitlementConflictException;
import com.sixpay.security.application.port.output.M2mEntitlementStore;
import com.sixpay.security.domain.authorization.M2mEntitlementOperation;
import com.sixpay.security.domain.authorization.M2mEntitlementPolicy;
import com.sixpay.security.domain.authorization.M2mEntitlementPolicy.ProjectionStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Security-owned JPA mutations; dedicated single-statement read model for request authorization. */
public final class JpaM2mEntitlementStoreAdapter implements M2mEntitlementStore {
    private static final String DESIRED = "DESIRED";
    private static final String EFFECTIVE = "EFFECTIVE";
    private final M2mEntitlementPolicySpringDataRepository policies;
    private final M2mEntitlementScopeSpringDataRepository scopes;
    private final M2mEntitlementOperationSpringDataRepository operations;
    private final JdbcTemplate jdbc;

    public JpaM2mEntitlementStoreAdapter(M2mEntitlementPolicySpringDataRepository policies,
            M2mEntitlementScopeSpringDataRepository scopes, M2mEntitlementOperationSpringDataRepository operations,
            JdbcTemplate jdbc) {
        this.policies = Objects.requireNonNull(policies);
        this.scopes = Objects.requireNonNull(scopes);
        this.operations = Objects.requireNonNull(operations);
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override public Optional<M2mEntitlementPolicy> lockPolicy(UUID identityId) {
        return policies.findLocked(identityId).map(policy -> {
            Set<String> desired = new HashSet<>();
            Set<String> effective = new HashSet<>();
            for (var row : scopes.findAllByMachineIdentityId(identityId)) {
                switch (row.scopeKind()) {
                    case DESIRED -> desired.add(row.scope());
                    case EFFECTIVE -> effective.add(row.scope());
                    default -> throw new IllegalStateException("Invalid persisted scope kind");
                }
            }
            return new M2mEntitlementPolicy(policy.policyVersion(), desired, effective, policy.projectionStatus());
        });
    }

    @Override public void insertInitialPolicy(UUID identityId, Instant now) {
        if (policies.existsById(identityId)) throw new M2mEntitlementConflictException();
        policies.saveAndFlush(new M2mEntitlementPolicyJpaEntity(identityId, now));
    }

    @Override public void replacePolicy(UUID identityId, M2mEntitlementPolicy before,
                                        M2mEntitlementPolicy after, Instant now) {
        if (policies.compareAndSet(identityId, before.version(), before.projectionStatus(),
                after.version(), after.projectionStatus(), now) != 1) throw new M2mEntitlementConflictException();
        Map<M2mEntitlementScopeJpaEntity.Key, M2mEntitlementScopeJpaEntity> target = new HashMap<>();
        addRows(target, identityId, DESIRED, after.desiredScopes());
        addRows(target, identityId, EFFECTIVE, after.effectiveScopes());
        var removed = new ArrayList<M2mEntitlementScopeJpaEntity>();
        for (var existing : scopes.findAllByMachineIdentityId(identityId)) {
            if (target.remove(existing.key()) == null) removed.add(existing);
        }
        if (!removed.isEmpty()) { scopes.deleteAll(removed); scopes.flush(); }
        if (!target.isEmpty()) scopes.saveAllAndFlush(target.values());
    }

    private static void addRows(Map<M2mEntitlementScopeJpaEntity.Key, M2mEntitlementScopeJpaEntity> target,
                                UUID id, String kind, Set<String> values) {
        for (var scope : values) {
            var row = new M2mEntitlementScopeJpaEntity(id, kind, scope);
            target.put(row.key(), row);
        }
    }

    @Override public Optional<M2mEntitlementOperation> findOperation(UUID identityId, String correlationId) {
        return operations.findById(new M2mEntitlementOperationJpaEntity.Key(identityId, correlationId))
                .map(M2mEntitlementOperationJpaEntity::toDomain);
    }

    @Override public void insertOperation(M2mEntitlementOperation op) {
        var key = new M2mEntitlementOperationJpaEntity.Key(op.machineIdentityId(), op.correlationId());
        if (operations.existsById(key)) throw new M2mEntitlementConflictException();
        operations.saveAndFlush(new M2mEntitlementOperationJpaEntity(op));
    }

    @Override public void transitionOperation(UUID identityId, String correlationId, long targetVersion,
                                              ProjectionStatus status, Instant now) {
        if (status == ProjectionStatus.PENDING) throw new IllegalArgumentException("Invalid projection result");
        if (operations.transition(identityId, correlationId, targetVersion, ProjectionStatus.PENDING, status, now) != 1)
            throw new M2mEntitlementConflictException();
    }

    @Override public Optional<String> findAuthorizedPartner(String clientId, String requiredScope) {
        // One MVCC snapshot for the identity barrier, policy and scope. No JPA entity cache or remote request.
        var partners = jdbc.query("""
            SELECT m.partner_identifier
              FROM security_partner_machine_identities m
              JOIN security_m2m_entitlement_policies p ON p.machine_identity_id = m.id
             WHERE m.machine_subject = ? AND m.enabled = TRUE AND m.emergency_revoked = FALSE
               AND p.version > 0 AND p.projection_status = 'CONFIRMED'
               AND EXISTS (SELECT 1 FROM security_m2m_entitlement_scopes s
                   WHERE s.machine_identity_id = m.id AND s.scope_kind = 'EFFECTIVE' AND s.scope = ?)
               AND EXISTS (SELECT 1 FROM security_m2m_entitlement_scopes s
                   WHERE s.machine_identity_id = m.id AND s.scope_kind = 'DESIRED' AND s.scope = ?)
            """, (rs, row) -> rs.getString(1), clientId, requiredScope, requiredScope);
        return partners.size() == 1 ? Optional.of(partners.getFirst()) : Optional.empty();
    }
}
