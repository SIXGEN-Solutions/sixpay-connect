package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;
import java.util.Objects;
import java.util.Set;

/** Local durable orchestration support; no provider calls and no transaction across I/O. */
public final class M2mLifecycleGuard {
    private final M2mLifecycleCoordinationService coordination;
    public M2mLifecycleGuard(M2mLifecycleCoordinationService coordination) {
        this.coordination = Objects.requireNonNull(coordination);
    }
    public Operation begin(String client, String partner, String correlation, String actor, Kind kind, boolean replayAllowed) {
        var reserved = coordination.reserve(client, partner, correlation, actor, kind);
        if (reserved.isPresent()) {
            var op = reserved.orElseThrow();
            return coordination.transition(op.id(), op.version(), State.RESERVED, State.IN_FLIGHT);
        }
        if (replayAllowed) {
            var op = coordination.find(client, correlation).orElseThrow(M2mLifecycleGuard::conflict);
            if (op.kind() == kind && op.partner().equals(partner) && op.state() == State.COMPLETED) {
                coordination.requireCurrent(op);
                return op;
            }
        }
        throw conflict();
    }
    public Operation resumeRotation(String client, String partner, String correlation) {
        var op = coordination.find(client, correlation).orElseThrow(M2mLifecycleGuard::conflict);
        if (op.kind() != Kind.ROTATION || !op.partner().equals(partner) || op.state() != State.IN_FLIGHT)
            throw conflict();
        coordination.requireCurrent(op);
        return op;
    }
    public void check(Operation op) { coordination.requireCurrent(op); }
    public void complete(Operation op) {
        if (op.state() == State.COMPLETED) { check(op); return; }
        coordination.transition(op.id(), op.version(), State.IN_FLIGHT, State.COMPLETED);
    }
    public void unresolved(Operation op) {
        if (op == null || op.state() != State.IN_FLIGHT) return;
        try { coordination.transition(op.id(), op.version(), State.IN_FLIGHT, State.UNRESOLVED); }
        catch (RuntimeException ignored) { /* original durable claim remains; no blind release */ }
    }
    static Set<String> confirmedScopes(M2mEntitlementManagementUseCase entitlements, String client, String partner) {
        var p = entitlements.get(client);
        if (!client.equals(p.clientId()) || !partner.equals(p.partnerIdentifier())
                || !"CONFIRMED".equals(p.projectionStatus()) || !p.desiredScopes().equals(p.effectiveScopes()))
            throw conflict();
        return p.effectiveScopes();
    }
    public static final class Conflict extends IllegalStateException {
        private Conflict() { super("M2M coordination conflict or reconciliation required"); }
    }
    private static Conflict conflict() { return new Conflict(); }
    public boolean hasCompleted(String client, String partner, String correlation, Kind kind) {
        return coordination.find(client, correlation)
                .filter(op -> op.kind() == kind && op.partner().equals(partner) && op.state() == State.COMPLETED)
                .isPresent();
    }
}
