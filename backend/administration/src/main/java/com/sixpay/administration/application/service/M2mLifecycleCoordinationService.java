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
        if (!expected.equals(current) || !expected.partner().equals(guard.partner()) || guard.revocationReserved())
            throw new IllegalStateException("Coordination conflict");
    }
    private static boolean allowed(State from, State to) {
        return (from == State.RESERVED && (to == State.IN_FLIGHT || to == State.UNRESOLVED))
                || (from == State.IN_FLIGHT && (to == State.COMPLETED || to == State.UNRESOLVED));
    }
    private static void require(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max || !value.equals(value.strip())
                || value.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Invalid coordination metadata");
    }
}
