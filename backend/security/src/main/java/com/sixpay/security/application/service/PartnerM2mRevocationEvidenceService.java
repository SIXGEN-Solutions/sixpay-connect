package com.sixpay.security.application.service;

import com.sixpay.security.application.port.input.PartnerM2mRevocationAuditEvidenceQuery;
import com.sixpay.security.application.port.input.PartnerM2mRevocationReconciliationAuditUseCase;
import com.sixpay.security.application.port.output.PartnerM2mRevocationEvidencePort;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.authentication.CurrentUserProvider;
import com.sixpay.security.domain.administration.SecurityAuditEvent;
import com.sixpay.security.domain.administration.SecurityAuditEventType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Instant;
import java.util.Objects;

/** Local Security foundation, not an exposed reconciliation API. */
public class PartnerM2mRevocationEvidenceService implements PartnerM2mRevocationAuditEvidenceQuery,
        PartnerM2mRevocationReconciliationAuditUseCase {
    private final PartnerM2mRevocationEvidencePort evidence;
    private final SecurityAuditPort audit;
    private final CurrentUserProvider users;

    public PartnerM2mRevocationEvidenceService(PartnerM2mRevocationEvidencePort evidence,
            SecurityAuditPort audit, CurrentUserProvider users) {
        this.evidence = Objects.requireNonNull(evidence);
        this.audit = Objects.requireNonNull(audit);
        this.users = Objects.requireNonNull(users);
    }

    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public boolean hasCommittedRevocation(String client, String partner, String correlation, String originalActor) {
        adminActor();
        validateTarget(client, partner, correlation, originalActor);
        return evidence.hasEvidence(client, partner, correlation, originalActor);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(String client, String partner, String correlation, String originalActor, Evidence proof) {
        String actor = adminActor();
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Writable reconciliation transaction required");
        }
        validateTarget(client, partner, correlation, originalActor);
        if (proof == null || proof.realm() == null || !proof.realm().matches("[A-Za-z0-9._-]{1,128}")
                || proof.proofTime() == null || proof.proofTime().isAfter(Instant.now())
                || proof.visibilityEvidenceReference() == null || proof.operationId() == null
                || proof.claimVersion() < 1 || proof.claimVersion() == Long.MAX_VALUE
                || proof.confinement() == null) {
            throw new IllegalArgumentException("Invalid reconciliation evidence");
        }
        if (!evidence.lockAndVerify(client, partner, correlation, originalActor)) {
            throw new IllegalStateException("Historical Security revocation evidence not confirmed");
        }
        String detail = "realm=" + proof.realm() + ";proofTime=" + proof.proofTime()
                + ";visibilityEvidenceReference=" + proof.visibilityEvidenceReference()
                + ";operationId=" + proof.operationId() + ";claimVersion=" + proof.claimVersion();
        audit.record(new SecurityAuditEvent(SecurityAuditEventType.M2M_REVOCATION_RECONCILED,
                actor, null, null, "KEYCLOAK", detail, Instant.now(), client, partner, correlation,
                proof.confinement().name()));
    }

    private String adminActor() {
        var user = users.requireCurrentUser();
        if (!user.hasAuthority("ROLE_ADMIN") || user.passwordChangeRequired()) {
            throw new AccessDeniedException("ADMIN role required");
        }
        return required(user.subject(), 150);
    }

    private static void validateTarget(String client, String partner, String correlation, String originalActor) {
        if (!required(client, 128).matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) {
            throw new IllegalArgumentException("Invalid clientId");
        }
        required(partner, 64);
        required(correlation, 150);
        required(originalActor, 150);
    }

    private static String required(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max || !value.equals(value.strip())
                || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid reconciliation metadata");
        }
        return value;
    }
}
