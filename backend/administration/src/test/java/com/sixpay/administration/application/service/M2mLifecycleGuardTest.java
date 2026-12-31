package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class M2mLifecycleGuardTest {
    final M2mLifecycleCoordinationService coordination = mock(M2mLifecycleCoordinationService.class);
    final M2mLifecycleGuard guard = new M2mLifecycleGuard(coordination);
    Operation op(Kind kind, State state, long version) {
        return new Operation(UUID.randomUUID(), "client", "P", "C", "admin", kind, state, version);
    }
    @Test void reserveBeforeAnyOperationAndRetainRotationUntilFinalization() {
        var reserved = op(Kind.ROTATION, State.RESERVED, 0);
        var active = new Operation(reserved.id(), "client", "P", "C", "admin", Kind.ROTATION, State.IN_FLIGHT, 1);
        when(coordination.reserve("client", "P", "C", "admin", Kind.ROTATION)).thenReturn(Optional.of(reserved));
        when(coordination.transition(reserved.id(), 0, State.RESERVED, State.IN_FLIGHT)).thenReturn(active);
        assertEquals(active, guard.begin("client", "P", "C", "admin", Kind.ROTATION, false));
        when(coordination.find("client", "C")).thenReturn(Optional.of(active));
        assertEquals(active, guard.resumeRotation("client", "P", "C"));
        verify(coordination, never()).transition(active.id(), 1, State.IN_FLIGHT, State.COMPLETED);
        guard.complete(active);
        verify(coordination).transition(active.id(), 1, State.IN_FLIGHT, State.COMPLETED);
    }
    @Test void conflictDoesNotStealAnExistingClaim() {
        when(coordination.reserve("client", "P", "C", "admin", Kind.ACTIVATION)).thenReturn(Optional.empty());
        when(coordination.find("client", "C")).thenReturn(Optional.of(op(Kind.ROTATION, State.IN_FLIGHT, 1)));
        assertThrows(IllegalStateException.class, () -> guard.begin("client", "P", "C", "admin", Kind.ACTIVATION, true));
        verify(coordination, never()).transition(any(), anyLong(), any(), any());
    }
    @Test void uncertainOutcomeNeverReleasesClaim() {
        var active = op(Kind.ENTITLEMENTS, State.IN_FLIGHT, 1);
        guard.unresolved(active);
        verify(coordination).transition(active.id(), 1, State.IN_FLIGHT, State.UNRESOLVED);
        verify(coordination, never()).transition(active.id(), 1, State.IN_FLIGHT, State.COMPLETED);
    }
}
