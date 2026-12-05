package com.sixpay.security.application.service;

import com.sixpay.security.application.exception.PartnerMachineIdentityConflictException;
import com.sixpay.security.application.exception.PartnerMachineIdentityNotFoundException;
import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.output.PartnerMachineIdentityManagementPort;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.domain.administration.SecurityAuditEvent;
import com.sixpay.security.domain.administration.SecurityAuditEventType;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.Objects;

/** Writes a Security association and its immutable success audit in the same transaction. */
public class PartnerMachineIdentityMutationService {
    private final PartnerMachineIdentityManagementPort port;
    private final SecurityAuditPort audit;

    public PartnerMachineIdentityMutationService(PartnerMachineIdentityManagementPort port, SecurityAuditPort audit) {
        this.port = Objects.requireNonNull(port);
        this.audit = Objects.requireNonNull(audit);
    }

    @Transactional
    public PartnerMachineIdentityAdministrationView createDisabled(String subject, String partner,
            String actor, String correlationId) {
        var existing = port.find(subject);
        if (existing.isPresent()) {
            if (!existing.get().partnerIdentifier().equals(partner)) {
                throw new PartnerMachineIdentityConflictException();
            }
            return existing.get();
        }
        var created = port.insertDisabled(subject, partner);
        audit.record(new SecurityAuditEvent(SecurityAuditEventType.M2M_LINK_CREATED, actor, null, null,
                "SIXPAY", null, Instant.now(), subject, partner, correlationId, "CREATED"));
        return created;
    }

    @Transactional
    public PartnerMachineIdentityAdministrationView enable(String subject, String partner, String actor,
            String correlationId) {
        var existing = port.findForUpdate(subject).orElseThrow(PartnerMachineIdentityNotFoundException::new);
        if (!partner.equals(existing.partnerIdentifier())) throw new PartnerMachineIdentityConflictException();
        if (existing.enabled()) return existing;
        var result = port.enable(subject);
        audit.record(new SecurityAuditEvent(SecurityAuditEventType.M2M_LINK_ENABLED, actor, null, null,
                "SIXPAY", null, Instant.now(), subject, partner, correlationId, "ENABLED"));
        return result;
    }

    /** Commit the durable access barrier and its audit in the same Security transaction. */
    @Transactional
    public PartnerMachineIdentityAdministrationView emergencyRevoke(String subject, String partner,
            String actor, String correlationId) {
        var existing = port.findForUpdate(subject).orElseThrow(PartnerMachineIdentityNotFoundException::new);
        if (!partner.equals(existing.partnerIdentifier())) throw new PartnerMachineIdentityConflictException();
        var result = port.emergencyRevoke(subject);
        // Audit on every accepted emergency request, including a previously disabled machine.
        audit.record(new SecurityAuditEvent(SecurityAuditEventType.M2M_LINK_DISABLED, actor, null, null,
                "SIXPAY", null, Instant.now(), subject, partner, correlationId, "REVOKED"));
        return result;
    }

    @Transactional
    public PartnerMachineIdentityAdministrationView disable(String subject, String actor,
            String correlationId) {
        var existing = port.findForUpdate(subject).orElseThrow(PartnerMachineIdentityNotFoundException::new);
        if (!existing.enabled()) return existing;
        var result = port.disable(subject);
        audit.record(new SecurityAuditEvent(SecurityAuditEventType.M2M_LINK_DISABLED, actor, null, null,
                "SIXPAY", null, Instant.now(), subject, result.partnerIdentifier(), correlationId, "DISABLED"));
        return result;
    }
}
