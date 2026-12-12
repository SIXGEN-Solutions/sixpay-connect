package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class M2mLifecycleRecoveryTest {
    private final M2mLifecycleCoordinationPort store = mock(M2mLifecycleCoordinationPort.class);
    private final M2mLifecycleCoordinationService service = new M2mLifecycleCoordinationService(store);
    private final Operation operation = new Operation(UUID.randomUUID(), "client", "P", "corr", "admin",
            Kind.ACTIVATION, State.UNRESOLVED, 2);
    @Test void recoveryRequiresQuiescence() {
        assertThrows(IllegalStateException.class, () -> service.claimActivationRecovery("client", "P", "corr", "admin", false));
        verifyNoInteractions(store);
    }
    @Test void revocationBlocksRecovery() {
        when(store.lockOrCreate("client", "P")).thenReturn(new Client("P", true));
        assertThrows(IllegalStateException.class, () -> service.claimActivationRecovery("client", "P", "corr", "admin", true));
        verify(store, never()).transition(any(), any());
    }
    @Test void claimsUnresolvedOnlyOnce() {
        when(store.lockOrCreate("client", "P")).thenReturn(new Client("P", false));
        when(store.find("client", "corr")).thenReturn(Optional.of(operation));
        when(store.transition(operation, State.RECOVERY_IN_FLIGHT)).thenReturn(true, false);
        var claim = service.claimActivationRecovery("client", "P", "corr", "admin", true);
        assertEquals(State.RECOVERY_IN_FLIGHT, claim.state());
        assertEquals(3, claim.version());
        assertThrows(IllegalStateException.class, () -> service.claimActivationRecovery("client", "P", "corr", "admin", true));
    }
    @Test void revocationDoesNotClaimConvergenceWhileOrdinaryOperationUnfinished() {
        var revoke = new Operation(UUID.randomUUID(), "client", "P", "rev", "admin", Kind.REVOCATION, State.IN_FLIGHT, 1);
        when(store.lockOrCreate("client", "P")).thenReturn(new Client("P", true));
        when(store.find(revoke.id())).thenReturn(Optional.of(revoke));
        when(store.hasUnfinishedOrdinary("client")).thenReturn(true);
        assertThrows(IllegalStateException.class, () -> service.requireRevocationConvergence(revoke));
    }
}
