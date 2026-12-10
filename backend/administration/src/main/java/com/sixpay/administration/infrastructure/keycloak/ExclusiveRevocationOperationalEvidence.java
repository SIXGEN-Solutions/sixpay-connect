package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase.Command;
import com.sixpay.administration.application.port.output.M2mRevocationOperationalEvidencePort;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.Operation;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.Kind;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.State;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/** Invocation binding, not physical fencing. No runtime bean until an independently
 * qualified enforcement authority is available. A local lock cannot prove quiescence. */
final class ExclusiveRevocationOperationalEvidence implements M2mRevocationOperationalEvidencePort {
    /** Internal integration boundary. The authority must enforce exclusive admission,
     * genuine human session and physical fencing independently of this adapter.
     * acquire must either return ownership of a fence or leave no fence acquired.
     * A fence may not expire or be released by another invocation during TX2. */
    interface Authority {
        Optional<Fence> acquire(Command command, String actor, UUID invocation);
    }
    interface Fence {
        /** Independently observed history, not copied from the command. */
        Operation historical();
        UUID invocation();
        String actor();
        UUID evidenceReference();
        /** Exact interrupted operation diagnosed independently, or empty. */
        Optional<Operation> diagnosedInterruption();
        /** Nonblocking local check of the continuously enforced fence. No I/O. */
        boolean stillHeld();
        /** Release invocation ownership only, not physical maintenance controls or D12.
         * The authority must keep physical exclusion until safe restoration. */
        void release();
    }
    private final Authority authority;
    private final AtomicBoolean occupied = new AtomicBoolean();
    private final AtomicBoolean quarantined = new AtomicBoolean();

    ExclusiveRevocationOperationalEvidence(Authority authority) {
        this.authority = Objects.requireNonNull(authority);
    }

    @Override public Optional<Lease> acquire(Command command, String actor) {
        if (!valid(command, actor) || quarantined.get() || !occupied.compareAndSet(false, true))
            return Optional.empty();
        Fence fence = null;
        boolean handedOff = false;
        try {
            UUID invocation = UUID.randomUUID();
            fence = authority.acquire(command, actor, invocation).orElse(null);
            if (fence == null) return Optional.empty();
            Operation historical = fence.historical();
            if (!invocation.equals(fence.invocation()) || !actor.equals(fence.actor())
                    || fence.evidenceReference() == null || !matches(command, historical)
                    || !fence.stillHeld()) return Optional.empty();
            boolean interrupted = historical.state() == State.RECOVERY_IN_FLIGHT;
            if (interrupted && !fence.diagnosedInterruption().filter(historical::equals).isPresent())
                return Optional.empty();
            var lease = new BoundLease(fence, historical, interrupted);
            handedOff = true;
            return Optional.of(lease);
        } catch (RuntimeException ex) {
            // An exception before ownership is returned may leave uncertain authority state.
            if (fence == null) quarantined.set(true);
            return Optional.empty();
        } finally {
            if (!handedOff) release(fence);
        }
    }
    private void release(Fence fence) {
        try { if (fence != null) fence.release(); }
        catch (RuntimeException ex) { quarantined.set(true); }
        finally { occupied.set(false); }
    }
    private static boolean valid(Command c, String actor) {
        return c != null && actor != null && !actor.isBlank()
                && c.clientId() != null && c.clientId().matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
                && validText(c.partnerIdentifier(), 64) && validText(c.correlationId(), 150)
                && "REMOTE_IN_FLIGHT".equals(c.expectedStatus()) && c.priorWorkersStopped()
                && c.expectedVersion() >= 0 && c.expectedVersion() <= Long.MAX_VALUE-2;
    }
    private static boolean validText(String value, int max) {
        return value != null && !value.isBlank() && value.length() <= max
                && value.equals(value.strip()) && value.chars().noneMatch(Character::isISOControl);
    }
    private static boolean matches(Command c, Operation o) {
        return o != null && o.id() != null && o.actor() != null && !o.actor().isBlank()
                && o.kind() == Kind.REVOCATION && c.clientId().equals(o.client())
                && c.partnerIdentifier().equals(o.partner()) && c.correlationId().equals(o.correlation())
                && c.expectedVersion() == o.version()
                && (o.state() == State.UNRESOLVED || o.state() == State.RECOVERY_IN_FLIGHT);
    }
    private final class BoundLease implements Lease {
        private final Fence fence;
        private final Operation historical;
        private final Operation expectedClaim;
        private final boolean interrupted;
        private final Thread owner = Thread.currentThread();
        private final AtomicBoolean closed = new AtomicBoolean();
        private boolean checkedBeforeClaim;
        private boolean lost;
        BoundLease(Fence fence, Operation historical, boolean interrupted) {
            this.fence = fence;
            this.historical = historical;
            this.interrupted = interrupted;
            this.expectedClaim = new Operation(historical.id(), historical.client(), historical.partner(),
                    historical.correlation(), historical.actor(), Kind.REVOCATION,
                    State.RECOVERY_IN_FLIGHT, historical.version()+1);
        }
        private boolean live() {
            if (Thread.currentThread() != owner || closed.get() || lost) return false;
            try { if (fence.stillHeld()) return true; }
            catch (RuntimeException ex) { /* fail closed */ }
            lost = true;
            quarantined.set(true);
            return false;
        }
        @Override public boolean confirmsBeforeClaim(Operation operation, boolean recovery) {
            if (!live()) return false;
            if (!historical.equals(operation) || recovery != interrupted) {
                lost = true;
                return false;
            }
            checkedBeforeClaim = true;
            return true;
        }
        @Override public boolean confirmsClaim(Operation claim) {
            if (!live()) return false;
            if (!checkedBeforeClaim || !expectedClaim.equals(claim)) {
                lost = true;
                return false;
            }
            return true;
        }
        @Override public void close() {
            // Foreign threads must not release exclusion under a committing owner.
            if (Thread.currentThread() != owner || !closed.compareAndSet(false, true)) return;
            release(fence);
        }
    }
}
