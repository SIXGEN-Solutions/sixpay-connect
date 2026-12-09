package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase.*;
import com.sixpay.administration.application.port.output.M2mRevocationOperationalEvidencePort;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.*;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PartnerM2mRevocationReconciliationServiceTest {
    final M2mLifecycleCoordinationService lifecycle = mock(M2mLifecycleCoordinationService.class);
    final M2mRevocationRecoveryCoordinationService coordination = mock(M2mRevocationRecoveryCoordinationService.class);
    final KeycloakM2mRevocationConfinementPort provider = mock(KeycloakM2mRevocationConfinementPort.class);
    final M2mRevocationAtomicFinalizationService finalization = mock(M2mRevocationAtomicFinalizationService.class);
    final M2mRevocationOperationalEvidencePort operational = mock(M2mRevocationOperationalEvidencePort.class);
    final M2mRevocationOperationalEvidencePort.Lease lease = mock(M2mRevocationOperationalEvidencePort.Lease.class);
    final CurrentUserProvider users = mock(CurrentUserProvider.class);
    final UUID id = UUID.randomUUID();
    final Command cmd = new Command("client","P","C","REMOTE_IN_FLIGHT",2,true);
    final Operation historical = op(State.UNRESOLVED,2);
    final Operation claim = op(State.RECOVERY_IN_FLIGHT,3);
    final Target target = new Target("client","P","C",id,3);
    final Proof proof = new Proof(target,"realm",Instant.now(),UUID.randomUUID(),Confinement.ABSENT,null);
    final PartnerM2mRevocationReconciliationService service = service(true);
    Operation op(State state,long version) { return new Operation(id,"client","P","C","original",Kind.REVOCATION,state,version); }
    PartnerM2mRevocationReconciliationService service(boolean enabled) {
        return new PartnerM2mRevocationReconciliationService(lifecycle,coordination,provider,finalization,operational,users,enabled);
    }
    @BeforeEach void setup() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("recovery","recovery",Set.of("ROLE_ADMIN")));
        when(operational.acquire(cmd,"recovery")).thenReturn(Optional.of(lease));
        when(lifecycle.find("client","C")).thenReturn(Optional.of(historical));
        when(lease.confirmsBeforeClaim(any(),anyBoolean())).thenReturn(true);
        when(lease.confirmsClaim(claim)).thenReturn(true);
        when(coordination.claim(eq("client"),eq("P"),eq("C"),eq(State.UNRESOLVED),eq(2L),any())).thenAnswer(inv -> {
            M2mRevocationRecoveryCoordinationService.VerifiedQuiescence check = inv.getArgument(5);
            if (!check.confirms(historical,false)) throw new IllegalStateException("claim rejected");
            return claim;
        });
        when(provider.prove(target)).thenReturn(proof);
        when(finalization.complete(eq(claim),eq(proof),any())).thenAnswer(inv -> {
            M2mRevocationAtomicFinalizationService.VerifiedFinalizationQuiescence check = inv.getArgument(2);
            if (!check.confirms(claim)) throw new IllegalStateException("finalization rejected");
            return op(State.COMPLETED,4);
        });
    }
    @Test void successAfterFinalizationAndLeaseHeldInOrder() {
        var result = service.reconcile(cmd);
        assertEquals(new Result("client","P","C",ProviderConfinement.ABSENT,false,true,true,"COMPLETED","COMPLETED",4),result);
        var order = inOrder(operational,lifecycle,coordination,provider,finalization,lease);
        order.verify(operational).acquire(cmd,"recovery");
        order.verify(lifecycle).find("client","C");
        order.verify(coordination).claim(eq("client"),eq("P"),eq("C"),eq(State.UNRESOLVED),eq(2L),any());
        order.verify(provider).prove(target);
        order.verify(finalization).complete(eq(claim),eq(proof),any());
        order.verify(lease).close();
    }
    @Test void maintenanceDisabled() {
        assertThrows(IllegalStateException.class,()->service(false).reconcile(cmd));
        verifyNoInteractions(operational,lifecycle,coordination,provider,finalization);
    }
    @Test void nonAdminRejected() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("user","user",Set.of("ROLE_MANAGER")));
        assertThrows(AccessDeniedException.class,()->service.reconcile(cmd));
        verifyNoInteractions(operational,lifecycle,coordination,provider,finalization);
    }
    @Test void passwordChangeRequiredRejected() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("user","user",Set.of("ROLE_ADMIN"),true));
        assertThrows(AccessDeniedException.class,()->service.reconcile(cmd));
        verifyNoInteractions(operational,lifecycle,coordination,provider,finalization);
    }
    @Test void invalidAttestationOrVersionRejected() {
        assertThrows(IllegalArgumentException.class,()->service.reconcile(new Command("client","P","C","REMOTE_IN_FLIGHT",2,false)));
        assertThrows(IllegalArgumentException.class,()->service.reconcile(new Command("client","P","C","REMOTE_IN_FLIGHT",Long.MAX_VALUE,true)));
        verifyNoInteractions(operational,lifecycle,coordination,provider,finalization);
    }
    @Test void missingOperationalProofNeverClaims() {
        when(operational.acquire(cmd,"recovery")).thenReturn(Optional.empty());
        assertThrows(IllegalStateException.class,()->service.reconcile(cmd));
        verifyNoInteractions(lifecycle,coordination,provider,finalization);
    }
    @Test void staleOrCompletedNeverClaims() {
        when(lifecycle.find("client","C")).thenReturn(Optional.of(op(State.COMPLETED,2)),Optional.of(op(State.UNRESOLVED,1)));
        assertThrows(IllegalStateException.class,()->service.reconcile(cmd));
        assertThrows(IllegalStateException.class,()->service.reconcile(cmd));
        verifyNoInteractions(coordination,provider,finalization);
        verify(lease,times(2)).close();
    }
    @Test void claimFailureNeverCallsProvider() {
        when(lease.confirmsBeforeClaim(historical,false)).thenReturn(false);
        assertThrows(IllegalStateException.class,()->service.reconcile(cmd));
        verifyNoInteractions(provider,finalization); verify(lease).close();
    }
    @Test void providerFailureNeverFinalizesOrRetries() {
        when(provider.prove(target)).thenThrow(new ProofException(Failure.INDEPENDENT_EVIDENCE_UNAVAILABLE));
        assertThrows(ProofException.class,()->service.reconcile(cmd));
        verify(provider).prove(target); verifyNoInteractions(finalization); verify(lease).close();
    }
    @Test void quiescenceLostAfterProviderRead() {
        when(lease.confirmsClaim(claim)).thenReturn(true,false);
        assertThrows(IllegalStateException.class,()->service.reconcile(cmd));
        verify(provider).prove(target); verifyNoInteractions(finalization); verify(lease).close();
    }
    @Test void finalizationFailurePropagatesWithoutRetry() {
        when(finalization.complete(eq(claim),eq(proof),any())).thenThrow(new IllegalStateException("commit failed"));
        assertThrows(IllegalStateException.class,()->service.reconcile(cmd));
        verify(finalization).complete(eq(claim),eq(proof),any()); verify(lease).close();
    }
    @Test void interruptedClaimRequiresDiagnosis() {
        var interrupted=op(State.RECOVERY_IN_FLIGHT,2);
        when(lifecycle.find("client","C")).thenReturn(Optional.of(interrupted));
        when(coordination.claim(eq("client"),eq("P"),eq("C"),eq(State.RECOVERY_IN_FLIGHT),eq(2L),any())).thenAnswer(inv -> {
            M2mRevocationRecoveryCoordinationService.VerifiedQuiescence check=inv.getArgument(5);
            if (!check.confirms(interrupted,true)) throw new IllegalStateException("diagnosis missing");
            return claim;
        });
        when(lease.confirmsBeforeClaim(interrupted,true)).thenReturn(false);
        assertThrows(IllegalStateException.class,()->service.reconcile(cmd));
        verifyNoInteractions(provider,finalization);
        when(lease.confirmsBeforeClaim(interrupted,true)).thenReturn(true);
        assertEquals(4,service.reconcile(cmd).lifecycleVersion());
    }
    @Test void rejectsEnclosingTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try { assertThrows(IllegalStateException.class,()->service.reconcile(cmd)); }
        finally { TransactionSynchronizationManager.setActualTransactionActive(false); }
        verifyNoInteractions(operational,lifecycle,coordination,provider,finalization);
    }
}
