package com.sixpay.administration.application.service;

import com.sixpay.administration.application.model.KeycloakM2mClientView;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.administration.application.port.output.M2mEmergencyRevocationOperationPort;
import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PartnerM2mEmergencyRevocationServiceTest {
    KeycloakM2mClientAdministrationPort keycloak = mock(KeycloakM2mClientAdministrationPort.class);
    PartnerMachineIdentityManagementUseCase identities = mock(PartnerMachineIdentityManagementUseCase.class);
    CurrentUserProvider users = mock(CurrentUserProvider.class);
    M2mEmergencyRevocationOperationPort operations = mock(M2mEmergencyRevocationOperationPort.class);
    PartnerM2mEmergencyRevocationService service =
            new PartnerM2mEmergencyRevocationService(keycloak, identities, users, operations);

    private static PartnerMachineIdentityAdministrationView link(boolean enabled) {
        return new PartnerMachineIdentityAdministrationView(UUID.randomUUID(), "machine-1", "PARTNER-1",
                enabled, null, null);
    }
    @BeforeEach void admin() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("admin", "admin", Set.of("ROLE_ADMIN")));
        when(identities.findAdministrative("machine-1")).thenReturn(Optional.of(link(true)));
    }
    @Test void refusesNonAdminBeforeMutation() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("user", "user", Set.of("ROLE_USER")));
        assertThrows(AccessDeniedException.class, () -> service.revoke("machine-1", "PARTNER-1", "corr"));
        verifyNoInteractions(keycloak, identities, operations);
    }
    @Test void duplicateClaimNeverContactsKeycloak() {
        when(operations.reserve("machine-1", "PARTNER-1", "corr", "admin")).thenReturn(false);
        assertThrows(M2mEmergencyRevocationConflictException.class,
                () -> service.revoke("machine-1", "PARTNER-1", "corr"));
        verify(identities, never()).emergencyRevoke(anyString(), anyString(), anyString());
        verifyNoInteractions(keycloak);
    }
    @Test void containmentPrecedesProviderDisable() {
        when(operations.reserve("machine-1", "PARTNER-1", "corr", "admin")).thenReturn(true);
        when(identities.isEmergencyRevoked("machine-1")).thenReturn(true);
        when(identities.findAdministrative("machine-1")).thenReturn(Optional.of(link(false)));
        when(keycloak.disable("machine-1")).thenReturn(new KeycloakM2mClientView("machine-1", false));
        when(keycloak.findExact("machine-1")).thenReturn(Optional.of(new KeycloakM2mClientView("machine-1", false)));
        assertFalse(service.revoke("machine-1", "PARTNER-1", "corr").machineAssociationEnabled());
        var order = inOrder(identities, keycloak);
        order.verify(identities).emergencyRevoke("machine-1", "PARTNER-1", "corr");
        order.verify(keycloak).disable("machine-1");
    }
    @Test void remoteTimeoutDoesNotRetry() {
        when(operations.reserve("machine-1", "PARTNER-1", "corr", "admin")).thenReturn(true);
        when(identities.isEmergencyRevoked("machine-1")).thenReturn(true);
        when(identities.findAdministrative("machine-1")).thenReturn(Optional.of(link(false)));
        when(keycloak.disable("machine-1")).thenThrow(new IllegalStateException("timeout"));
        assertThrows(IllegalStateException.class, () -> service.revoke("machine-1", "PARTNER-1", "corr"));
        verify(keycloak, times(1)).disable("machine-1");
        verify(operations, never()).transition("machine-1", "corr", "REMOTE_IN_FLIGHT", "COMPLETED");
    }
}
