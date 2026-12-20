package com.sixpay.administration.application.service;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class M2mLifecycleCoordinationServiceTest {
    final M2mLifecycleCoordinationPort store = mock(M2mLifecycleCoordinationPort.class);
    final M2mLifecycleCoordinationService service = new M2mLifecycleCoordinationService(store);
    @Test void invalidInputNeverTouchesStore() {
        assertThrows(IllegalArgumentException.class, () -> service.reserve("bad/client", "P", "C", "A", Kind.ACTIVATION));
        verifyNoInteractions(store);
    }
    @Test void revokedOrWrongOwnerNeverInserts() {
        when(store.lockOrCreate("client", "P")).thenReturn(new Client("P", true), new Client("OTHER", false));
        assertTrue(service.reserve("client", "P", "C", "A", Kind.ACTIVATION).isEmpty());
        assertTrue(service.reserve("client", "P", "C", "A", Kind.ACTIVATION).isEmpty());
        verify(store, never()).insert(any());
    }
    @Test void unresolvedAndCompletedCannotBeReopened() {
        for (State state : new State[]{State.UNRESOLVED, State.COMPLETED})
            assertThrows(IllegalArgumentException.class, () -> service.transition(UUID.randomUUID(), 1, state, State.IN_FLIGHT));
        verifyNoInteractions(store);
    }
}
