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
import org.springframework.security.access.AccessDeniedException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PartnerM2mActivationServiceTest {
    KeycloakM2mClientAdministrationPort keycloak = mock(KeycloakM2mClientAdministrationPort.class);
    PartnerMachineIdentityManagementUseCase identities = mock(PartnerMachineIdentityManagementUseCase.class);
    PartnerProvisioningEligibilityPort partners = mock(PartnerProvisioningEligibilityPort.class);
    CurrentUserProvider users = mock(CurrentUserProvider.class);
    M2mActivationOperationPort operations = mock(M2mActivationOperationPort.class);
    PartnerM2mActivationService service = new PartnerM2mActivationService(keycloak, identities,
            partners, users, operations);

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
    @Test void rejectsNonAdminWithoutProviderContact() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("user", "user", Set.of("ROLE_USER")));
        assertThrows(AccessDeniedException.class, () -> service.activate("machine-1", "PARTNER-1", "corr-1"));
        verifyNoInteractions(keycloak, identities, operations);
    }
    @Test void rejectsInactivePartnerWithoutProviderContact() {
        when(partners.isActivePartner("PARTNER-1")).thenReturn(false);
        assertThrows(IllegalStateException.class, () -> service.activate("machine-1", "PARTNER-1", "corr-1"));
        verifyNoInteractions(keycloak, operations);
    }
    @Test void marksUnknownOnProviderTimeoutAndNeverEnablesSecurity() {
        when(operations.reserve("machine-1", "PARTNER-1", "corr-1", "admin")).thenReturn(true);
        when(operations.load("machine-1")).thenReturn(new M2mActivationOperationPort.Operation(
                "machine-1", "PARTNER-1", "corr-1", "admin", "STARTED"));
        when(keycloak.findExact("machine-1")).thenReturn(Optional.of(new KeycloakM2mClientView("machine-1", false)));
        when(keycloak.enable("machine-1")).thenThrow(new IllegalStateException("timeout"));
        assertThrows(IllegalStateException.class, () -> service.activate("machine-1", "PARTNER-1", "corr-1"));
        verify(operations).transition("machine-1", "corr-1", "REMOTE_IN_FLIGHT", "UNKNOWN");
        verify(identities, never()).enable(anyString(), anyString(), anyString());
    }
}
