package com.sixpay.security.infrastructure.authentication.machine;

import com.sixpay.security.domain.authorization.M2mEntitlementPolicy.ProjectionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "security_m2m_entitlement_policies")
public class M2mEntitlementPolicyJpaEntity implements Persistable<UUID> {
    @Id @Column(name = "machine_identity_id", nullable = false, updatable = false)
    private UUID machineIdentityId;
    @Column(name = "version", nullable = false)
    private long policyVersion;
    @Enumerated(EnumType.STRING) @Column(name = "projection_status", nullable = false, length = 16)
    private ProjectionStatus projectionStatus;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Transient private boolean newEntity = true;
    @Override public UUID getId() { return machineIdentityId; }
    @Override public boolean isNew() { return newEntity; }
    @PostLoad @PostPersist private void markPersisted() { newEntity = false; }

    protected M2mEntitlementPolicyJpaEntity() { }
    public M2mEntitlementPolicyJpaEntity(UUID identityId, Instant now) {
        this.machineIdentityId = identityId;
        this.policyVersion = 0;
        this.projectionStatus = ProjectionStatus.CONFIRMED;
        this.updatedAt = now;
    }
    public long policyVersion() { return policyVersion; }
    public ProjectionStatus projectionStatus() { return projectionStatus; }
}
