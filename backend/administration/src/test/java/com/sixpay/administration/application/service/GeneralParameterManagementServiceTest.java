package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.output.GeneralParameterManagementPort;
import com.sixpay.administration.domain.model.GeneralParameter;
import com.sixpay.administration.domain.model.GeneralParameterChange;
import com.sixpay.common.time.TimeProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GeneralParameterManagementServiceTest {
    private GeneralParameterManagementPort port;
    private GeneralParameterManagementService service;

    @BeforeEach
    void setUp() {
        port = mock(GeneralParameterManagementPort.class);
        TimeProvider clock = mock(TimeProvider.class);
        when(clock.now()).thenReturn(Instant.parse("2026-11-20T12:00:00Z"));
        service = new GeneralParameterManagementService(port, clock);
    }

    @Test
    void createAddsCurrentValueAndHistory() {
        when(port.find("TEST_KEY")).thenReturn(Optional.empty());
        GeneralParameter result = service.create("TEST_KEY", "10", "Example", "Initial value", "admin");
        assertEquals("10", result.valeurCode());
        verify(port).insert(result);
        ArgumentCaptor<GeneralParameterChange> change = ArgumentCaptor.forClass(GeneralParameterChange.class);
        verify(port).appendHistory(change.capture());
        assertEquals("CREATE", change.getValue().operation());
        assertNull(change.getValue().oldValue());
        assertEquals("admin", change.getValue().actor());
    }

    @Test
    void duplicateIsRejected() {
        when(port.find("TEST_KEY")).thenReturn(Optional.of(new GeneralParameter("TEST_KEY", "9", null)));
        assertThrows(GeneralParameterManagementService.GeneralParameterConflictException.class,
                () -> service.create("TEST_KEY", "10", null, "Reason", "admin"));
        verify(port, never()).insert(any());
    }

    @Test
    void updateRecordsOldAndNewValue() {
        when(port.findForUpdate("TEST_KEY")).thenReturn(Optional.of(new GeneralParameter("TEST_KEY", "9", null)));
        service.update("TEST_KEY", "10", "Updated", "Reviewed", "admin");
        ArgumentCaptor<GeneralParameterChange> change = ArgumentCaptor.forClass(GeneralParameterChange.class);
        verify(port).appendHistory(change.capture());
        assertEquals("9", change.getValue().oldValue());
        assertEquals("10", change.getValue().newValue());
        assertEquals("UPDATE", change.getValue().operation());
    }

    @Test
    void unchangedUpdateDoesNotCreateHistory() {
        when(port.findForUpdate("TEST_KEY")).thenReturn(Optional.of(new GeneralParameter("TEST_KEY", "9", null)));
        service.update("TEST_KEY", "9", null, "No change", "admin");
        verify(port, never()).replace(any());
        verify(port, never()).appendHistory(any());
    }

    @Test
    void invalidInputIsRejectedBeforePersistence() {
        assertThrows(IllegalArgumentException.class,
                () -> service.create("TEST KEY", "10", null, "Reason", "admin"));
        assertThrows(IllegalArgumentException.class,
                () -> service.create("TEST_KEY", "", null, "Reason", "admin"));
        verify(port, never()).insert(any());
    }
}
