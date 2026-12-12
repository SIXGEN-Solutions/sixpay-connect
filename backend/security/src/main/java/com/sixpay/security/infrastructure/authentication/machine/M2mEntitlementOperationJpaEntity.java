package com.sixpay.security.infrastructure.authentication.machine;

import com.sixpay.security.domain.authorization.M2mEntitlementOperation;
import com.sixpay.security.domain.authorization.M2mEntitlementPolicy.ProjectionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "security_m2m_entitlement_operations")
@IdClass(M2mEntitlementOperationJpaEntity.Key.class)
public class M2mEntitlementOperationJpaEntity implements Persistable<M2mEntitlementOperationJpaEntity.Key> {
    @Id @Column(name = "machine_identity_id", nullable = false, updatable = false)
    private UUID machineIdentityId;
    @Id @Column(name = "correlation_id", nullable = false, updatable = false, length = 150)
    private String correlationId;
    @Column(name = "expected_version", nullable = false, updatable = false)
    private long expectedVersion;
    @Column(name = "target_version", nullable = false, updatable = false)
    private long targetVersion;
    @Column(name = "partner_identifier", nullable = false, updatable = false, length = 64)
    private String partnerIdentifier;
    @Column(name = "actor_subject", nullable = false, updatable = false, length = 150)
    private String actorSubject;
    @Column(name = "reason", nullable = false, updatable = false, length = 500)
    private String reason;
    @Column(name = "canonical_request", nullable = false, updatable = false, columnDefinition = "text")
    private String canonicalRequest;
    @Enumerated(EnumType.STRING) @Column(name = "projection_status", nullable = false, length = 16)
    private ProjectionStatus projectionStatus;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Transient private boolean newEntity = true;
    @Override public Key getId() { return new Key(machineIdentityId, correlationId); }
    @Override public boolean isNew() { return newEntity; }
    @PostLoad @PostPersist private void markPersisted() { newEntity = false; }

    protected M2mEntitlementOperationJpaEntity() { }
    public M2mEntitlementOperationJpaEntity(M2mEntitlementOperation op) {
        machineIdentityId = op.machineIdentityId(); correlationId = op.correlationId();
        expectedVersion = op.expectedVersion(); targetVersion = op.targetVersion();
        partnerIdentifier = op.partnerIdentifier(); actorSubject = op.actorSubject();
        reason = op.reason(); canonicalRequest = op.canonicalRequest(); projectionStatus = op.projectionStatus();
        createdAt = op.createdAt(); updatedAt = op.updatedAt();
    }
    public M2mEntitlementOperation toDomain() {
        return new M2mEntitlementOperation(machineIdentityId, correlationId, expectedVersion, targetVersion,
                partnerIdentifier, actorSubject, reason, canonicalRequest, projectionStatus, createdAt, updatedAt);
    }
    public static class Key implements Serializable {
        private static final long serialVersionUID = 1L;
        private UUID machineIdentityId;
        private String correlationId;
        public Key() { }
        public Key(UUID id, String correlation) { machineIdentityId = id; correlationId = correlation; }
        @Override public boolean equals(Object other) {
            return other instanceof Key key && Objects.equals(machineIdentityId, key.machineIdentityId)
                    && Objects.equals(correlationId, key.correlationId);
        }
        @Override public int hashCode() { return Objects.hash(machineIdentityId, correlationId); }
    }
}
