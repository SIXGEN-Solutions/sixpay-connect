package com.sixpay.security.application.service;

import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.domain.administration.SecurityAuditEvent;
import com.sixpay.security.domain.administration.SecurityAuditEventType;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.Objects;

/** Must be invoked through a separate Spring bean AFTER mutation transaction exits. */
public class PartnerMachineIdentityRejectionAuditService {
    private final SecurityAuditPort audit;

    public PartnerMachineIdentityRejectionAuditService(SecurityAuditPort audit) {
        this.audit = Objects.requireNonNull(audit);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void rejected(String subject, String partner, String actor, String correlationId, String reasonCode) {
        audit.record(new SecurityAuditEvent(SecurityAuditEventType.M2M_LINK_REJECTED, actor, null,
                null, "SIXPAY", reasonCode, Instant.now(), subject, partner, correlationId, "REJECTED"));
    }
}
