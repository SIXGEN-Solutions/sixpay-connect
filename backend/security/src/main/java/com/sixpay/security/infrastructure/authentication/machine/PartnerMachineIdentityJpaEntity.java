package com.sixpay.security.infrastructure.authentication.machine;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "security_partner_machine_identities")
public class PartnerMachineIdentityJpaEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "machine_subject", nullable = false, unique = true, length = 255)
    private String machineSubject;

    @Column(name = "partner_identifier", nullable = false, length = 64)
    private String partnerIdentifier;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "emergency_revoked", nullable = false)
    private boolean emergencyRevoked;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PartnerMachineIdentityJpaEntity() {
    }

    public UUID id() {
        return id;
    }

    public String machineSubject() {
        return machineSubject;
    }

    public String partnerIdentifier() {
        return partnerIdentifier;
    }

    public boolean enabled() {
        return enabled;
    }
    public boolean emergencyRevoked() { return emergencyRevoked; }

    public Instant createdAt() { return createdAt; }
    public Instant updatedAt() { return updatedAt; }

    public static PartnerMachineIdentityJpaEntity newDisabled(UUID id, String subject,
            String partner, Instant now) {
        PartnerMachineIdentityJpaEntity result = new PartnerMachineIdentityJpaEntity();
        result.id = id;
        result.machineSubject = subject;
        result.partnerIdentifier = partner;
        result.enabled = false;
        result.createdAt = now;
        result.updatedAt = now;
        return result;
    }

    public void enable(Instant now) {
        if (emergencyRevoked) throw new IllegalStateException("Emergency-revoked machine cannot be reactivated");
        if (!enabled) { enabled = true; updatedAt = now; }
    }

    public void emergencyRevoke(Instant now) {
        if (!emergencyRevoked || enabled) {
            emergencyRevoked = true;
            enabled = false;
            updatedAt = now;
        }
    }

    public void disable(Instant now) {
        if (enabled) { enabled = false; updatedAt = now; }
    }
}
