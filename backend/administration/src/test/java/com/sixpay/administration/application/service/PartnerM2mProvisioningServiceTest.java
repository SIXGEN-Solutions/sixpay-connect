package com.sixpay.administration.application.service;

import com.sixpay.administration.application.model.KeycloakM2mClientView;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;
import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.administration.application.port.output.PartnerProvisioningEligibilityPort;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PartnerM2mProvisioningServiceTest {
    private KeycloakM2mClientAdministrationPort keycloak;
    private PartnerMachineIdentityManagementUseCase identities;
    private PartnerProvisioningEligibilityPort partners;
    private CurrentUserProvider users;
    private PartnerM2mProvisioningService service;

    @BeforeEach void setup() {
        keycloak = mock(KeycloakM2mClientAdministrationPort.class);
        identities = mock(PartnerMachineIdentityManagementUseCase.class);
        partners = mock(PartnerProvisioningEligibilityPort.class);
        users = mock(CurrentUserProvider.class);
        service = new PartnerM2mProvisioningService(keycloak, identities, partners, users);
        when(users.requireCurrentUser()).thenReturn(
                new AuthenticatedUser("admin-subject", "admin", Set.of("ROLE_ADMIN")));
        when(partners.isActivePartner("PARTNER-1")).thenReturn(true);
        when(keycloak.isAudienceCompliant("machine-1")).thenReturn(true);
        when(identities.findAdministrative("machine-1")).thenReturn(Optional.empty());
    }

    private static PartnerMachineIdentityAdministrationView link(String partner, boolean enabled) {
        return new PartnerMachineIdentityAdministrationView(
                UUID.randomUUID(), "machine-1", partner, enabled, null, null);
    }

    @Test void provisionsAndVerifiesBothResourcesDisabled() {
        var disabled = link("PARTNER-1", false);
        when(keycloak.createDisabled("machine-1")).thenReturn(new KeycloakM2mClientView("machine-1", false));
        when(identities.createDisabled("machine-1", "PARTNER-1", "cid-1")).thenReturn(disabled);
        when(keycloak.findExact("machine-1")).thenReturn(Optional.of(new KeycloakM2mClientView("machine-1", false)));
        when(identities.findAdministrative("machine-1"))
                .thenReturn(Optional.empty(), Optional.of(disabled));
        var result = service.provisionDisabled("machine-1", "PARTNER-1", "cid-1");
        assertEquals("machine-1", result.clientId());
        assertFalse(result.keycloakEnabled());
        assertFalse(result.machineAssociationEnabled());
        verify(keycloak).createDisabled("machine-1");
        verify(identities).createDisabled("machine-1", "PARTNER-1", "cid-1");
    }

    @Test void coordinatedProvisioningReservesBeforeProviderAndReplayIsReadOnly() {
        var coordination = mock(M2mLifecycleCoordinationService.class);
        var entitlements = mock(M2mEntitlementManagementUseCase.class);
        var id = UUID.randomUUID();
        var reserved = new Operation(id,"machine-1","PARTNER-1","cid-1","admin-subject",Kind.PROVISIONING,State.RESERVED,0);
        var active = new Operation(id,"machine-1","PARTNER-1","cid-1","admin-subject",Kind.PROVISIONING,State.IN_FLIGHT,1);
        var complete = new Operation(id,"machine-1","PARTNER-1","cid-1","admin-subject",Kind.PROVISIONING,State.COMPLETED,2);
        when(coordination.reserve("machine-1","PARTNER-1","cid-1","admin-subject",Kind.PROVISIONING))
                .thenReturn(Optional.of(reserved), Optional.empty());
        when(coordination.transition(id,0,State.RESERVED,State.IN_FLIGHT)).thenReturn(active);
        when(coordination.find("machine-1","cid-1")).thenReturn(Optional.of(complete));
        var disabled = link("PARTNER-1",false);
        when(identities.findAdministrative("machine-1")).thenReturn(Optional.empty(),Optional.of(disabled));
        when(identities.createDisabled("machine-1","PARTNER-1","cid-1")).thenReturn(disabled);
        when(keycloak.createDisabled("machine-1")).thenReturn(new KeycloakM2mClientView("machine-1",false));
        when(keycloak.findExact("machine-1")).thenReturn(Optional.of(new KeycloakM2mClientView("machine-1",false)));
        when(entitlements.get("machine-1")).thenReturn(new M2mEntitlementManagementUseCase.PolicyView(
                "machine-1","PARTNER-1",Set.of(),Set.of(),0,"CONFIRMED"));
        var coordinated = new PartnerM2mProvisioningService(keycloak,identities,partners,users,coordination,entitlements);
        assertFalse(coordinated.provisionDisabled("machine-1","PARTNER-1","cid-1").keycloakEnabled());
        assertFalse(coordinated.provisionDisabled("machine-1","PARTNER-1","cid-1").keycloakEnabled());
        var order = inOrder(coordination,keycloak,identities);
        order.verify(coordination).transition(id,0,State.RESERVED,State.IN_FLIGHT);
        order.verify(keycloak).createDisabled("machine-1");
        order.verify(identities).createDisabled("machine-1","PARTNER-1","cid-1");
        order.verify(coordination).transition(id,1,State.IN_FLIGHT,State.COMPLETED);
        verify(keycloak,times(1)).createDisabled("machine-1");
        verify(identities,times(1)).createDisabled("machine-1","PARTNER-1","cid-1");
    }

    @Test void nonAdminNeverCallsProvider() {
        when(users.requireCurrentUser()).thenReturn(
                new AuthenticatedUser("user", "user", Set.of("ROLE_USER")));
        assertThrows(AccessDeniedException.class,
                () -> service.provisionDisabled("machine-1", "PARTNER-1", "cid-1"));
        verifyNoInteractions(keycloak);
    }

    @Test void inactivePartnerNeverCallsProvider() {
        when(partners.isActivePartner("PARTNER-1")).thenReturn(false);
        assertThrows(IllegalStateException.class,
                () -> service.provisionDisabled("machine-1", "PARTNER-1", "cid-1"));
        verifyNoInteractions(keycloak);
    }

    @Test void conflictingExistingAssociationNeverCallsProvider() {
        when(identities.findAdministrative("machine-1")).thenReturn(Optional.of(link("OTHER", false)));
        assertThrows(IllegalStateException.class,
                () -> service.provisionDisabled("machine-1", "PARTNER-1", "cid-1"));
        verifyNoInteractions(keycloak);
    }

    @Test void enabledExistingAssociationNeverCallsProvider() {
        when(identities.findAdministrative("machine-1")).thenReturn(Optional.of(link("PARTNER-1", true)));
        assertThrows(IllegalStateException.class,
                () -> service.provisionDisabled("machine-1", "PARTNER-1", "cid-1"));
        verifyNoInteractions(keycloak);
    }

    @Test void uncertainKeycloakResultDoesNotCreateSecurityLink() {
        when(keycloak.createDisabled("machine-1")).thenThrow(new IllegalStateException("UNKNOWN_OUTCOME"));
        assertThrows(IllegalStateException.class,
                () -> service.provisionDisabled("machine-1", "PARTNER-1", "cid-1"));
        verify(identities, never()).createDisabled(anyString(), anyString(), anyString());
        verify(keycloak, times(1)).createDisabled("machine-1");
    }

    @Test void securityFailureDoesNotEnableOrRetryKeycloak() {
        when(keycloak.createDisabled("machine-1")).thenReturn(new KeycloakM2mClientView("machine-1", false));
        when(identities.createDisabled("machine-1", "PARTNER-1", "cid-1"))
                .thenThrow(new IllegalStateException("audit unavailable"));
        assertThrows(IllegalStateException.class,
                () -> service.provisionDisabled("machine-1", "PARTNER-1", "cid-1"));
        verify(keycloak, times(1)).createDisabled("machine-1");
        verify(keycloak, never()).disable(anyString());
    }

    @Test void activeKeycloakResponseStopsBeforeSecurityMutation() {
        when(keycloak.createDisabled("machine-1")).thenReturn(new KeycloakM2mClientView("machine-1", true));
        assertThrows(IllegalStateException.class,
                () -> service.provisionDisabled("machine-1", "PARTNER-1", "cid-1"));
        verify(identities, never()).createDisabled(anyString(), anyString(), anyString());
    }
}
