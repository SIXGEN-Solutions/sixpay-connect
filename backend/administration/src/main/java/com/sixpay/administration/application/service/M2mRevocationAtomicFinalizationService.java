package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.output.M2mRevocationRecoveryCoordinationPort;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.Proof;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.Target;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.Confinement;
import com.sixpay.security.application.port.input.PartnerM2mRevocationReconciliationAuditUseCase;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** TX2 only. Trusted in-process caller must establish human ADMIN, maintenance,
 * real independent quiescence and an actual same-execution provider proof outside TX2.
 * No runtime bean, HTTP endpoint, provider I/O or automatic retry in B.5.
 */
public class M2mRevocationAtomicFinalizationService {
    private static final Duration MAX_PROOF_AGE = Duration.ofMinutes(1);
    private final M2mRevocationRecoveryCoordinationPort store;
    private final M2mRevocationRecoveryCoordinationService coordination;
    private final PartnerM2mRevocationReconciliationAuditUseCase audit;
    private final String expectedRealm;

    /** Must check independently established exclusion of workers and IAM mutations
     * for this exact claim, locally and without network I/O. Not an HTTP attestation.
     * Must remain valid until transaction completion, including after journal updates.
     */
    @FunctionalInterface
    public interface VerifiedFinalizationQuiescence {
        boolean confirms(Operation claim);
    }

    public M2mRevocationAtomicFinalizationService(M2mRevocationRecoveryCoordinationPort store,
            M2mRevocationRecoveryCoordinationService coordination,
            PartnerM2mRevocationReconciliationAuditUseCase audit, String expectedRealm) {
        this.store = Objects.requireNonNull(store);
        this.coordination = Objects.requireNonNull(coordination);
        this.audit = Objects.requireNonNull(audit);
        if (expectedRealm == null || !expectedRealm.matches("[A-Za-z0-9_-]{1,80}"))
            throw new IllegalArgumentException("Invalid expected realm");
        this.expectedRealm = expectedRealm;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public Operation complete(Operation claim, Proof proof, VerifiedFinalizationQuiescence quiescence) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new IllegalStateException("Writable finalization transaction required");
        validateProof(claim, proof, expectedRealm, Instant.now());
        if (quiescence == null) throw conflict();
        // Locks are retained in TX2. The existing Security audit repeats its proof under the identity lock.
        coordination.requireCurrentClaim(claim);
        validateProof(claim, proof, expectedRealm, Instant.now());
        if (!quiescence.confirms(claim)) throw conflict();
        if (!store.completeSpecializedRevocation(claim)) throw conflict();
        if (!store.transition(claim, State.COMPLETED)) throw conflict();
        var outcome = PartnerM2mRevocationReconciliationAuditUseCase.Confinement.valueOf(proof.confinement().name());
        audit.record(claim.client(), claim.partner(), claim.correlation(), claim.actor(),
                new PartnerM2mRevocationReconciliationAuditUseCase.Evidence(proof.realm(), proof.proofTime(),
                        proof.visibilityEvidenceReference(), claim.id(), claim.version(), outcome));
        // If the transaction waits or quiescence is lost, refuse commit; no provider calls here.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void beforeCommit(boolean readOnly) {
                if (readOnly) throw conflict();
                validateProof(claim, proof, expectedRealm, Instant.now());
                if (!quiescence.confirms(claim)) throw conflict();
            }
        });
        return new Operation(claim.id(), claim.client(), claim.partner(), claim.correlation(), claim.actor(),
                claim.kind(), State.COMPLETED, claim.version()+1);
    }

    static void validateProof(Operation claim, Proof proof, String expectedRealm, Instant now) {
        if (claim == null || claim.id() == null || claim.kind() != Kind.REVOCATION
                || claim.state() != State.RECOVERY_IN_FLIGHT || claim.version() < 1
                || claim.version() == Long.MAX_VALUE || proof == null || proof.confinement() == null
                || proof.visibilityEvidenceReference() == null || proof.proofTime() == null
                || !Objects.equals(expectedRealm, proof.realm()) || proof.proofTime().isAfter(now)
                || Duration.between(proof.proofTime(), now).compareTo(MAX_PROOF_AGE) > 0
                || !new Target(claim.client(), claim.partner(), claim.correlation(), claim.id(), claim.version())
                    .equals(proof.target())
                || (proof.confinement() == Confinement.ABSENT && proof.providerClientId() != null)
                || (proof.confinement() == Confinement.DISABLED && proof.providerClientId() == null))
            throw conflict();
    }

    private static IllegalStateException conflict() {
        return new com.sixpay.administration.application.port.input.RevocationReconciliationConflictException("Revocation finalization conflict or insufficient evidence");
    }
}
