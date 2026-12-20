package com.sixpay.security.infrastructure.authentication.machine;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "security_m2m_entitlement_scopes")
@IdClass(M2mEntitlementScopeJpaEntity.Key.class)
public class M2mEntitlementScopeJpaEntity {
    @Id @Column(name = "machine_identity_id", nullable = false, updatable = false)
    private UUID machineIdentityId;
    @Id @Column(name = "scope_kind", nullable = false, updatable = false, length = 16)
    private String scopeKind;
    @Id @Column(name = "scope", nullable = false, updatable = false, length = 64)
    private String scope;

    protected M2mEntitlementScopeJpaEntity() { }
    public M2mEntitlementScopeJpaEntity(UUID identityId, String kind, String scope) {
        this.machineIdentityId = identityId;
        this.scopeKind = kind;
        this.scope = scope;
    }
    public String scopeKind() { return scopeKind; }
    public String scope() { return scope; }
    public Key key() { return new Key(machineIdentityId, scopeKind, scope); }

    public static class Key implements Serializable {
        private static final long serialVersionUID = 1L;
        private UUID machineIdentityId;
        private String scopeKind;
        private String scope;
        public Key() { }
        public Key(UUID id, String kind, String scope) { this.machineIdentityId = id; this.scopeKind = kind; this.scope = scope; }
        @Override public boolean equals(Object other) {
            return other instanceof Key key && Objects.equals(machineIdentityId, key.machineIdentityId)
                    && Objects.equals(scopeKind, key.scopeKind) && Objects.equals(scope, key.scope);
        }
        @Override public int hashCode() { return Objects.hash(machineIdentityId, scopeKind, scope); }
    }
}
