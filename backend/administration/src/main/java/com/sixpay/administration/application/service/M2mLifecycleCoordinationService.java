package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Foundation only: trusted internal caller must establish ownership and business evidence. */
public class M2mLifecycleCoordinationService {
    private final M2mLifecycleCoordinationPort store;
    public M2mLifecycleCoordinationService(M2mLifecycleCoordinationPort store) {
        this.store = Objects.requireNonNull(store);
    }
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Optional<Operation> reserve(String client, String partner, String correlation,
                                       String actor, Kind kind) {
        if (client == null || !client.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))
            throw new IllegalArgumentException("Invalid client");
        require(partner, 64); require(correlation, 150); require(actor, 150);
        Objects.requireNonNull(kind);
        var guard = store.lockOrCreate(client, partner);
        if (!partner.equals(guard.partner()) || guard.revocationReserved()) return Optional.empty();
        if (kind != Kind.REVOCATION && store.hasLegacyBlocker(client)) return Optional.empty();
        var op = new Operation(UUID.randomUUID(), client, partner, correlation, actor, kind, State.RESERVED, 0);
        if (!store.insert(op)) return Optional.empty();
        if (kind == Kind.REVOCATION && !store.reserveRevocation(client))
            throw new IllegalStateException("Revocation reservation conflict");
        return Optional.of(op);
    }
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Operation transition(UUID id, long version, State expected, State next) {
        if (version < 0 || version == Long.MAX_VALUE || !allowed(expected, next))
            throw new IllegalArgumentException("Invalid coordination transition");
        var op = store.find(Objects.requireNonNull(id)).orElseThrow(() -> new IllegalStateException("Operation missing"));
        // Recovery revocations may only be finalized through the dedicated atomic path.
        if (op.kind() == Kind.REVOCATION && op.state() == State.RECOVERY_IN_FLIGHT)
            throw new IllegalStateException("Revocation recovery requires atomic finalization");
        var guard = store.lockOrCreate(op.client(), op.partner());
        if (!op.partner().equals(guard.partner()) || op.version() != version || op.state() != expected
                || (guard.revocationReserved() && op.kind() != Kind.REVOCATION && next != State.UNRESOLVED)
                || !store.transition(op, next)) throw new IllegalStateException("Coordination conflict");
        return new Operation(op.id(), op.client(), op.partner(), op.correlation(), op.actor(), op.kind(), next, version + 1);
    }
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Optional<Operation> find(UUID id) { return store.find(Objects.requireNonNull(id)); }
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Optional<Operation> find(String client, String correlation) {
        return store.find(client, correlation);
    }
    /** Short, local revalidation; never holds a SQL lock across provider I/O. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void requireCurrent(Operation expected) {
        Objects.requireNonNull(expected);
        var guard = store.lockOrCreate(expected.client(), expected.partner());
        var current = store.find(expected.id()).orElseThrow(() -> new IllegalStateException("Coordination missing"));
        if (!expected.equals(current) || !expected.partner().equals(guard.partner()) || (guard.revocationReserved() && expected.kind() != Kind.REVOCATION))
            throw new IllegalStateException("Coordination conflict");
        // A completed activation may be verified, not replayed across a live mutation.
        if (expected.kind() == Kind.ACTIVATION && expected.state() == State.COMPLETED
                && (store.hasUnfinishedOrdinary(expected.client()) || store.hasLegacyBlocker(expected.client())))
            throw new IllegalStateException("Activation verification conflicts with unfinished operation");
    }
    /** Operator-only claim, after attested quiescence. No remote mutation here. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Operation claimActivationRecovery(String client, String partner, String correlation,
            String actor, boolean priorWorkersStopped) {
        if (!priorWorkersStopped) throw new IllegalStateException("Prior workers must be stopped");
        require(partner, 64); require(correlation, 150); require(actor, 150);
        var guard = store.lockOrCreate(client, partner);
        if (!partner.equals(guard.partner()) || guard.revocationReserved())
            throw new IllegalStateException("Recovery blocked");
        var existing = store.find(client, correlation);
        if (existing.isEmpty()) {
            // Historical activation: explicit operator claim, never automatic backfill.
            var op = new Operation(UUID.randomUUID(), client, partner, correlation, actor,
                    Kind.ACTIVATION, State.RESERVED, 0);
            if (!store.insert(op) || !store.transition(op, State.RECOVERY_IN_FLIGHT))
                throw new IllegalStateException("Recovery claim conflict");
            return new Operation(op.id(), client, partner, correlation, actor,
                    Kind.ACTIVATION, State.RECOVERY_IN_FLIGHT, 1);
        }
        var op = existing.orElseThrow();
        if (op.kind() != Kind.ACTIVATION || !partner.equals(op.partner())
                || (op.state() != State.IN_FLIGHT && op.state() != State.UNRESOLVED)
                || op.version() == Long.MAX_VALUE || !store.transition(op, State.RECOVERY_IN_FLIGHT))
            throw new IllegalStateException("Recovery claim conflict");
        return new Operation(op.id(), op.client(), op.partner(), op.correlation(), op.actor(),
                op.kind(), State.RECOVERY_IN_FLIGHT, op.version()+1);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void requireRevocationConvergence(Operation expected) {
        var guard = store.lockOrCreate(expected.client(), expected.partner());
        if (!guard.revocationReserved() || !expected.partner().equals(guard.partner())
                || expected.kind() != Kind.REVOCATION || expected.state() != State.IN_FLIGHT
                || !store.find(expected.id()).filter(expected::equals).isPresent()
                || store.hasUnfinishedOrdinary(expected.client()))
            throw new IllegalStateException("Revocation convergence requires operator reconciliation");
    }

    private static boolean allowed(State from, State to) {
        return (from == State.RESERVED && (to == State.IN_FLIGHT || to == State.UNRESOLVED))
                || (from == State.IN_FLIGHT && (to == State.COMPLETED || to == State.UNRESOLVED))
                || (from == State.RECOVERY_IN_FLIGHT && (to == State.COMPLETED || to == State.UNRESOLVED));
    }
    private static void require(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max || !value.equals(value.strip())
                || value.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Invalid coordination metadata");
    }
}
