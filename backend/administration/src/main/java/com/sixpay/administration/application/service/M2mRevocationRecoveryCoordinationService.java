package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.output.M2mRevocationRecoveryCoordinationPort;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.security.application.port.input.PartnerM2mRevocationAuditEvidenceQuery;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.Objects;

/** Internal foundation only. No runtime bean or HTTP endpoint is exposed by B.4. */
public class M2mRevocationRecoveryCoordinationService {
    private final M2mRevocationRecoveryCoordinationPort store;
    private final PartnerM2mRevocationAuditEvidenceQuery security;

    /** A trusted internal caller must verify quiescence and diagnosis independently.
     * Never populate these arguments directly from an HTTP request attestation.
     * The confirmation implementation must be local, nonblocking and perform no provider I/O.
     */
    @FunctionalInterface
    public interface VerifiedQuiescence {
        boolean confirms(Operation expected, boolean interruptedRecovery);
    }

    public M2mRevocationRecoveryCoordinationService(M2mRevocationRecoveryCoordinationPort store,
            PartnerM2mRevocationAuditEvidenceQuery security) {
        this.store = Objects.requireNonNull(store);
        this.security = Objects.requireNonNull(security);
    }

    /** TX1: commit a durable claim. No provider access, creation, audit write or completion. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Operation claim(String client, String partner, String correlation, State expectedState,
                           long expectedVersion, VerifiedQuiescence quiescence) {
        validate(client, partner, correlation);
        if ((expectedState != State.UNRESOLVED && expectedState != State.RECOVERY_IN_FLIGHT)
                || expectedVersion < 0 || expectedVersion > Long.MAX_VALUE - 2 || quiescence == null)
            throw new IllegalArgumentException("Invalid recovery claim");
        var current = lockAndVerify(client, partner, correlation);
        if (current.state() != expectedState || current.version() != expectedVersion)
            throw conflict();
        // Reclaim requires explicit diagnosis of the exact interrupted version, not just stopped workers.
        if (!quiescence.confirms(current, expectedState == State.RECOVERY_IN_FLIGHT)) throw conflict();
        if (!security.hasCommittedRevocation(client, partner, correlation, current.actor())) throw conflict();
        if (!store.transition(current, State.RECOVERY_IN_FLIGHT)) throw conflict();
        return new Operation(current.id(), current.client(), current.partner(), current.correlation(),
                current.actor(), current.kind(), State.RECOVERY_IN_FLIGHT, current.version() + 1);
    }

    /** Future TX2 uses this under its own writable transaction; holds locks until caller completion.
     * Security audit writer must repeat Security proof under its identity lock in TX2.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireCurrentClaim(Operation expected) {
        Objects.requireNonNull(expected);
        validate(expected.client(), expected.partner(), expected.correlation());
        if (expected.kind() != Kind.REVOCATION || expected.state() != State.RECOVERY_IN_FLIGHT
                || expected.version() < 1 || expected.version() == Long.MAX_VALUE) throw conflict();
        var current = lockAndVerify(expected.client(), expected.partner(), expected.correlation());
        if (!expected.equals(current) || !security.hasCommittedRevocation(current.client(), current.partner(),
                current.correlation(), current.actor())) throw conflict();
    }

    private Operation lockAndVerify(String client, String partner, String correlation) {
        var guard = store.lockExisting(client).orElseThrow(M2mRevocationRecoveryCoordinationService::conflict);
        if (!partner.equals(guard.partner()) || !guard.revocationReserved()) throw conflict();
        var op = store.find(client, correlation).orElseThrow(M2mRevocationRecoveryCoordinationService::conflict);
        var journal = store.lockRevocation(client).orElseThrow(M2mRevocationRecoveryCoordinationService::conflict);
        if (op.kind() != Kind.REVOCATION || !client.equals(op.client()) || !partner.equals(op.partner())
                || !correlation.equals(op.correlation()) || !client.equals(journal.client())
                || !partner.equals(journal.partner()) || !correlation.equals(journal.correlation())
                || !Objects.equals(op.actor(), journal.actor()) || !"REMOTE_IN_FLIGHT".equals(journal.status())
                || store.hasUnfinishedOrdinary(client) || store.hasUnfinishedLegacyOrdinary(client)) throw conflict();
        require(op.actor(), 150);
        return op;
    }

    private static void validate(String client, String partner, String correlation) {
        if (client == null || !client.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))
            throw new IllegalArgumentException("Invalid client");
        require(partner, 64); require(correlation, 150);
    }
    private static void require(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max || !value.equals(value.strip())
                || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid recovery metadata");
    }
    private static IllegalStateException conflict() {
        return new com.sixpay.administration.application.port.input.RevocationReconciliationConflictException("Revocation recovery claim conflict or insufficient evidence");
    }
}
