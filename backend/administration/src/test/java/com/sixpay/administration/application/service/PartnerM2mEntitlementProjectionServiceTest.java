package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.output.KeycloakM2mEntitlementProjectionPort;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authentication.CurrentUserProvider;
import java.util.Optional;
import java.util.UUID;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;
import com.sixpay.security.application.port.input.M2mEntitlementConflictException;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase.*;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PartnerM2mEntitlementProjectionServiceTest {
    private final M2mEntitlementManagementUseCase security = mock(M2mEntitlementManagementUseCase.class);
    private final KeycloakM2mEntitlementProjectionPort provider = mock(KeycloakM2mEntitlementProjectionPort.class);
    private final PartnerM2mEntitlementProjectionService service = new PartnerM2mEntitlementProjectionService(security, provider);
    private final ReplaceCommand command = new ReplaceCommand("partner", List.of("payment.read"), 0, "corr", "test reason");
    private final PolicyView before = new PolicyView("client", "partner", Set.of(), Set.of(), 0, "CONFIRMED");
    private final PolicyView pending = new PolicyView("client", "partner", Set.of("payment.read"), Set.of(), 1, "PENDING");
    private final PolicyView confirmed = new PolicyView("client", "partner", Set.of("payment.read"), Set.of("payment.read"), 1, "CONFIRMED");
    private void reserve(boolean replay, PolicyView result) {
        when(security.get("client")).thenReturn(before);
        when(security.reserve("client", command)).thenReturn(new Reservation(result, replay));
    }
    @Test void reservesBeforeProviderAndConfirmsOnlyExactReadback() {
        reserve(false, pending);
        when(provider.replace("client", Set.of(), Set.of("payment.read"))).thenReturn(Set.of("payment.read"));
        when(security.confirm("client", "partner", "corr", 1, List.of("payment.read"))).thenReturn(confirmed);
        assertEquals(confirmed, service.replace("client", command));
        var ordered = inOrder(security, provider);
        ordered.verify(security).get("client");
        ordered.verify(security).reserve("client", command);
        ordered.verify(provider).replace("client", Set.of(), Set.of("payment.read"));
        ordered.verify(security).confirm("client", "partner", "corr", 1, List.of("payment.read"));
    }
    @Test void coordinatedProjectionClaimsBeforeSecurityAndProviderMutation() {
        reserve(false,pending);
        var coordination = mock(M2mLifecycleCoordinationService.class);
        var users = mock(CurrentUserProvider.class);
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("admin","admin",Set.of("ROLE_ADMIN")));
        var id = UUID.randomUUID();
        var reserved = new Operation(id,"client","partner","corr","admin",Kind.ENTITLEMENTS,State.RESERVED,0);
        var active = new Operation(id,"client","partner","corr","admin",Kind.ENTITLEMENTS,State.IN_FLIGHT,1);
        when(coordination.find("client","corr")).thenReturn(Optional.empty());
        when(coordination.reserve("client","partner","corr","admin",Kind.ENTITLEMENTS)).thenReturn(Optional.of(reserved));
        when(coordination.transition(id,0,State.RESERVED,State.IN_FLIGHT)).thenReturn(active);
        when(provider.replace("client",Set.of(),Set.of("payment.read"))).thenReturn(Set.of("payment.read"));
        when(security.confirm("client","partner","corr",1,List.of("payment.read"))).thenReturn(confirmed);
        var coordinated = new PartnerM2mEntitlementProjectionService(security,provider,coordination,users);
        assertEquals(confirmed,coordinated.replace("client",command));
        var order = inOrder(coordination,security,provider);
        order.verify(coordination).transition(id,0,State.RESERVED,State.IN_FLIGHT);
        order.verify(security).reserve("client",command);
        order.verify(provider).replace("client",Set.of(),Set.of("payment.read"));
        order.verify(security).confirm("client","partner","corr",1,List.of("payment.read"));
        order.verify(coordination).transition(id,1,State.IN_FLIGHT,State.COMPLETED);
    }
    @Test void staleVersionUsesPublicSecurityConflictWithoutMutation() {
        when(security.get("client")).thenReturn(confirmed);
        var coordination = mock(M2mLifecycleCoordinationService.class);
        var users = mock(CurrentUserProvider.class);
        when(coordination.find("client","corr")).thenReturn(Optional.empty());
        var coordinated = new PartnerM2mEntitlementProjectionService(security,provider,coordination,users);
        assertThrows(M2mEntitlementConflictException.class, () -> coordinated.replace("client",command));
        verify(coordination, never()).reserve(anyString(),anyString(),anyString(),anyString(),any());
        verify(security, never()).reserve(anyString(),any());
        verifyNoInteractions(provider);
    }
    @Test void coordinatedConflictNeverReservesSecurityOrCallsProvider() {
        when(security.get("client")).thenReturn(before);
        var coordination = mock(M2mLifecycleCoordinationService.class);
        var users = mock(CurrentUserProvider.class);
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("admin","admin",Set.of("ROLE_ADMIN")));
        when(coordination.find("client","corr")).thenReturn(Optional.empty());
        when(coordination.reserve("client","partner","corr","admin",Kind.ENTITLEMENTS)).thenReturn(Optional.empty());
        var coordinated = new PartnerM2mEntitlementProjectionService(security,provider,coordination,users);
        assertThrows(IllegalStateException.class, () -> coordinated.replace("client",command));
        verify(security,never()).reserve(anyString(),any());
        verifyNoInteractions(provider);
    }
    @Test void confirmedReplayNeverCallsProvider() {
        reserve(true, confirmed);
        assertEquals(confirmed, service.replace("client", command));
        verifyNoInteractions(provider);
    }
    @Test void pendingReplayNeverCallsProvider() {
        reserve(true, pending);
        assertThrows(KeycloakM2mEntitlementProjectionPort.ProjectionException.class, () -> service.replace("client", command));
        verifyNoInteractions(provider);
    }
    @Test void mismatchedReadbackMarksDriftWithoutConfirmation() {
        reserve(false, pending);
        when(provider.replace("client", Set.of(), Set.of("payment.read"))).thenReturn(Set.of());
        assertThrows(KeycloakM2mEntitlementProjectionPort.ProjectionException.class, () -> service.replace("client", command));
        verify(security).markUnconfirmed("client", "partner", "corr", 1, ProjectionFailure.DRIFT);
        verify(security, never()).confirm(anyString(), anyString(), anyString(), anyLong(), anyList());
    }
    @Test void uncertainProviderOutcomeNeverRetries() {
        reserve(false, pending);
        when(provider.replace("client", Set.of(), Set.of("payment.read"))).thenThrow(new KeycloakM2mEntitlementProjectionPort.ProjectionException(KeycloakM2mEntitlementProjectionPort.Failure.UNKNOWN));
        assertThrows(KeycloakM2mEntitlementProjectionPort.ProjectionException.class, () -> service.replace("client", command));
        verify(provider, times(1)).replace("client", Set.of(), Set.of("payment.read"));
        verify(security).markUnconfirmed("client", "partner", "corr", 1, ProjectionFailure.UNKNOWN);
    }
    @Test void failedSecurityConfirmationNeverReturnsSuccess() {
        reserve(false, pending);
        when(provider.replace("client", Set.of(), Set.of("payment.read"))).thenReturn(Set.of("payment.read"));
        when(security.confirm("client", "partner", "corr", 1, List.of("payment.read"))).thenThrow(new IllegalStateException());
        assertThrows(KeycloakM2mEntitlementProjectionPort.ProjectionException.class, () -> service.replace("client", command));
        verify(security).markUnconfirmed("client", "partner", "corr", 1, ProjectionFailure.UNKNOWN);
    }
}
