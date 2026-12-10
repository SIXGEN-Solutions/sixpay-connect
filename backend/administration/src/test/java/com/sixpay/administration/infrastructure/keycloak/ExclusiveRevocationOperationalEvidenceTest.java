package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase.Command;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.administration.infrastructure.keycloak.ExclusiveRevocationOperationalEvidence.*;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import static org.junit.jupiter.api.Assertions.*;

/** Synthetic fence only: these tests do not establish real physical exclusion. */
class ExclusiveRevocationOperationalEvidenceTest {
    private final Command command = new Command("client", "P", "C", "REMOTE_IN_FLIGHT", 2, true);
    private Operation history = new Operation(UUID.randomUUID(), "client", "P", "C", "original",
            Kind.REVOCATION, State.UNRESOLVED, 2);
    private Operation diagnosis;
    private boolean held = true;
    private boolean missing;
    private boolean wrongActor;
    private boolean wrongInvocation;
    private boolean missingReference;
    private boolean releaseFails;
    private int acquisitions;
    private int releases;
    private final ExclusiveRevocationOperationalEvidence source = new ExclusiveRevocationOperationalEvidence((c,a,i) -> {
        acquisitions++;
        if (missing) return Optional.empty();
        return Optional.of(new Fence() {
            public Operation historical() { return history; }
            public UUID invocation() { return wrongInvocation ? UUID.randomUUID() : i; }
            public String actor() { return wrongActor ? "other" : a; }
            public UUID evidenceReference() { return missingReference ? null : i; }
            public Optional<Operation> diagnosedInterruption() { return Optional.ofNullable(diagnosis); }
            public boolean stillHeld() { return held; }
            public void release() { releases++; if (releaseFails) throw new IllegalStateException(); }
        });
    });
    private Operation claim() {
        return new Operation(history.id(), history.client(), history.partner(), history.correlation(),
                history.actor(), Kind.REVOCATION, State.RECOVERY_IN_FLIGHT, history.version()+1);
    }
    @Test void exactHistoryAndClaimRemainBoundUntilClose() {
        try (var lease = source.acquire(command,"admin").orElseThrow()) {
            assertTrue(lease.confirmsBeforeClaim(history,false));
            assertTrue(lease.confirmsClaim(claim()));
            assertTrue(lease.confirmsClaim(claim()));
            assertEquals(0,releases);
        }
        assertEquals(1,releases);
    }
    @Test void absentAuthorityRefuses() {
        missing = true;
        assertTrue(source.acquire(command,"admin").isEmpty());
        assertEquals(0,releases);
    }
    @Test void incorrectActorRefuses() {
        wrongActor = true;
        assertTrue(source.acquire(command,"admin").isEmpty());
        assertEquals(1,releases);
    }
    @Test void incorrectInvocationRefuses() {
        wrongInvocation = true;
        assertTrue(source.acquire(command,"admin").isEmpty());
    }
    @Test void missingEvidenceReferenceRefuses() {
        missingReference = true;
        assertTrue(source.acquire(command,"admin").isEmpty());
    }
    @Test void wrongHistoryVersionRefuses() {
        history = claim();
        assertTrue(source.acquire(command,"admin").isEmpty());
    }
    @Test void interruptedRequiresExactDiagnosis() {
        history = new Operation(history.id(), "client", "P", "C", "original", Kind.REVOCATION,
                State.RECOVERY_IN_FLIGHT, 2);
        assertTrue(source.acquire(command,"admin").isEmpty());
        diagnosis = claim();
        assertTrue(source.acquire(command,"admin").isEmpty());
        diagnosis = history;
        try (var lease = source.acquire(command,"admin").orElseThrow()) {
            assertTrue(lease.confirmsBeforeClaim(history,true));
            assertTrue(lease.confirmsClaim(claim()));
        }
    }
    @Test void claimWithoutHistoricalCheckRefusesPermanently() {
        try (var lease = source.acquire(command,"admin").orElseThrow()) {
            assertFalse(lease.confirmsClaim(claim()));
            assertFalse(lease.confirmsBeforeClaim(history,false));
        }
    }
    @Test void wrongClaimRefusesPermanently() {
        try (var lease = source.acquire(command,"admin").orElseThrow()) {
            assertTrue(lease.confirmsBeforeClaim(history,false));
            assertFalse(lease.confirmsClaim(history));
            assertFalse(lease.confirmsClaim(claim()));
        }
    }
    @Test void lossBeforeClaimIsStickyAndQuarantines() {
        try (var lease = source.acquire(command,"admin").orElseThrow()) {
            held = false;
            assertFalse(lease.confirmsBeforeClaim(history,false));
            held = true;
            assertFalse(lease.confirmsBeforeClaim(history,false));
        }
        assertTrue(source.acquire(command,"admin").isEmpty());
    }
    @Test void lossAfterClaimRefusesFinalization() {
        try (var lease = source.acquire(command,"admin").orElseThrow()) {
            assertTrue(lease.confirmsBeforeClaim(history,false));
            assertTrue(lease.confirmsClaim(claim()));
            held = false;
            assertFalse(lease.confirmsClaim(claim()));
        }
    }
    @Test void concurrentInvocationAndForeignCloseCannotReleaseOwner() {
        try (var lease = source.acquire(command,"admin").orElseThrow()) {
            assertTrue(CompletableFuture.supplyAsync(() -> source.acquire(command,"other").isEmpty()).join());
            CompletableFuture.runAsync(lease::close).join();
            assertEquals(0,releases);
            assertEquals(1,acquisitions);
            assertTrue(lease.confirmsBeforeClaim(history,false));
        }
        assertEquals(1,releases);
    }
    @Test void closedLeaseCannotBeReusedAndCloseIsIdempotent() {
        var lease = source.acquire(command,"admin").orElseThrow();
        lease.close(); lease.close();
        assertFalse(lease.confirmsBeforeClaim(history,false));
        assertEquals(1,releases);
    }
    @Test void releaseFailureDoesNotThrowAndQuarantines() {
        var lease = source.acquire(command,"admin").orElseThrow();
        releaseFails = true;
        assertDoesNotThrow(lease::close);
        assertTrue(source.acquire(command,"admin").isEmpty());
    }
    @Test void invalidCommandNeverCallsAuthority() {
        assertTrue(source.acquire(new Command("client","P","C","REMOTE_IN_FLIGHT",2,false),"admin").isEmpty());
        assertEquals(0,acquisitions);
    }
}
