package com.sixpay.administration.application.service;

import com.sixpay.administration.application.model.KeycloakM2mClientView;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.administration.application.port.output.M2mActivationOperationPort;
import com.sixpay.administration.application.port.output.PartnerProvisioningEligibilityPort;
import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** PROV-4B.1 targeted tests; real PostgreSQL concurrency tests remain required. */
class PartnerM2mActivationConcurrencyTest {
    KeycloakM2mClientAdministrationPort keycloak = mock(KeycloakM2mClientAdministrationPort.class);
    PartnerMachineIdentityManagementUseCase identities = mock(PartnerMachineIdentityManagementUseCase.class);
    PartnerProvisioningEligibilityPort partners = mock(PartnerProvisioningEligibilityPort.class);
    CurrentUserProvider users = mock(CurrentUserProvider.class);
    M2mActivationOperationPort operations = mock(M2mActivationOperationPort.class);
    PartnerM2mActivationService service = new PartnerM2mActivationService(
            keycloak, identities, partners, users, operations);

    @BeforeEach void setup() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("admin", "admin", Set.of("ROLE_ADMIN")));
        when(partners.isActivePartner("PARTNER-1")).thenReturn(true);
        when(keycloak.isAudienceCompliant("machine-1")).thenReturn(true);
        when(identities.findAdministrative("machine-1")).thenReturn(Optional.of(link(false)));
    }
    private static PartnerMachineIdentityAdministrationView link(boolean enabled) {
        return new PartnerMachineIdentityAdministrationView(UUID.randomUUID(), "machine-1", "PARTNER-1",
                enabled, null, null);
    }
    private static M2mActivationOperationPort.Operation op(String status) {
        return new M2mActivationOperationPort.Operation("machine-1", "PARTNER-1", "corr-1", "admin", status);
    }
    @Test
    void existingRemoteInFlightNeverMutatesKeycloakOrSecurity() {
        when(operations.load("machine-1")).thenReturn(op("REMOTE_IN_FLIGHT"));
        assertThrows(IllegalStateException.class, () -> service.activate("machine-1", "PARTNER-1", "corr-1"));
        verify(keycloak, never()).enable(anyString());
        verify(identities, never()).enable(anyString(), anyString(), anyString());
    }
    @Test void existingSecurityInFlightNeverMutatesEitherResource() {
        when(operations.load("machine-1")).thenReturn(op("SECURITY_IN_FLIGHT"));
        assertThrows(IllegalStateException.class, () -> service.activate("machine-1", "PARTNER-1", "corr-1"));
        verify(keycloak, never()).enable(anyString());
        verify(identities, never()).enable(anyString(), anyString(), anyString());
    }
    @Test
    void concurrentClaimFailureNeverCallsProvider() {
        when(operations.load("machine-1")).thenReturn(op("STARTED"));
        doThrow(new IllegalStateException("CAS conflict")).when(operations).transition(
                "machine-1", "corr-1", "STARTED", "REMOTE_IN_FLIGHT");
        assertThrows(IllegalStateException.class, () -> service.activate("machine-1", "PARTNER-1", "corr-1"));
        verifyNoInteractions(keycloak);
        verify(identities, never()).enable(anyString(), anyString(), anyString());
    }
    @Test
    void unknownRemoteDisabledNeverRepeatsPut() {
        when(operations.load("machine-1")).thenReturn(op("UNKNOWN"));
        when(keycloak.findExact("machine-1")).thenReturn(Optional.of(new KeycloakM2mClientView("machine-1", false)));
        assertThrows(IllegalStateException.class, () -> service.activate("machine-1", "PARTNER-1", "corr-1"));
        verify(keycloak, never()).enable(anyString());
        verify(identities, never()).enable(anyString(), anyString(), anyString());
    }
    @Test
    void correlationConflictFailsBeforeProvider() {
        when(operations.load("machine-1")).thenReturn(new M2mActivationOperationPort.Operation(
                "machine-1", "PARTNER-1", "different", "admin", "STARTED"));
        assertThrows(IllegalStateException.class, () -> service.activate("machine-1", "PARTNER-1", "corr-1"));
        verifyNoInteractions(keycloak);
    }
    @Test
    void legacyUnknownNeverAutomaticallyRetriesSecurityEvenWhenKeycloakWasEnabled() {
        when(operations.load("machine-1")).thenReturn(op("UNKNOWN"));
        assertThrows(IllegalStateException.class,
                () -> service.activate("machine-1", "PARTNER-1", "corr-1"));
        verifyNoInteractions(keycloak);
        verify(identities, never()).enable(anyString(), anyString(), anyString());
        verify(operations, never()).transition(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void securityFailureRetainsPhaseMarkerAndNeverWritesLegacyUnknown() {
        when(operations.load("machine-1"))
                .thenReturn(op("REMOTE_CONFIRMED"));
        when(keycloak.findExact("machine-1"))
                .thenReturn(Optional.of(new KeycloakM2mClientView("machine-1", true)));
        doThrow(new IllegalStateException("Security audit commit failed"))
                .when(identities).enable("machine-1", "PARTNER-1", "corr-1");

        assertThrows(IllegalStateException.class,
                () -> service.activate("machine-1", "PARTNER-1", "corr-1"));
        verify(operations).transition("machine-1", "corr-1", "REMOTE_CONFIRMED", "SECURITY_IN_FLIGHT");
        verify(operations, never()).transition("machine-1", "corr-1", "SECURITY_IN_FLIGHT", "UNKNOWN");
        verify(operations, never()).transition("machine-1", "corr-1", "SECURITY_IN_FLIGHT", "COMPLETED");
    }
}
