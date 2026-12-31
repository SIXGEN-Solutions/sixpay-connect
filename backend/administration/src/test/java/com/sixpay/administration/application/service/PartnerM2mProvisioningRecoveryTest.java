package com.sixpay.administration.application.service;

import com.sixpay.administration.application.model.KeycloakM2mClientView;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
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
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PartnerM2mProvisioningRecoveryTest {
    private KeycloakM2mClientAdministrationPort keycloak;
    private PartnerMachineIdentityManagementUseCase identities;
    private PartnerProvisioningEligibilityPort partners;
    private PartnerM2mProvisioningService service;
    private AtomicBoolean keycloakExists;
    private AtomicBoolean linkExists;

    @BeforeEach void setup() {
        keycloakExists = new AtomicBoolean();
        linkExists = new AtomicBoolean();
        keycloak = mock(KeycloakM2mClientAdministrationPort.class);
        identities = mock(PartnerMachineIdentityManagementUseCase.class);
        partners = mock(PartnerProvisioningEligibilityPort.class);
        CurrentUserProvider users = mock(CurrentUserProvider.class);
        when(users.requireCurrentUser()).thenReturn(
                new AuthenticatedUser("admin-subject", "admin", Set.of("ROLE_ADMIN")));
        when(partners.isActivePartner("PARTNER-1")).thenReturn(true);
        when(keycloak.isAudienceCompliant("machine-1")).thenReturn(true);
        when(keycloak.createDisabled("machine-1")).thenAnswer(invocation -> {
            keycloakExists.set(true);
            return new KeycloakM2mClientView("machine-1", false);
        });
        when(keycloak.findExact("machine-1")).thenAnswer(invocation ->
                keycloakExists.get() ? Optional.of(new KeycloakM2mClientView("machine-1", false))
                        : Optional.empty());
        when(identities.findAdministrative("machine-1")).thenAnswer(invocation ->
                linkExists.get() ? Optional.of(link()) : Optional.empty());
        when(identities.createDisabled("machine-1", "PARTNER-1", "corr-1")).thenAnswer(invocation -> {
            linkExists.set(true);
            return link();
        });
        service = new PartnerM2mProvisioningService(keycloak, identities, partners, users);
    }

    private static PartnerMachineIdentityAdministrationView link() {
        return new PartnerMachineIdentityAdministrationView(
                UUID.randomUUID(), "machine-1", "PARTNER-1", false, null, null);
    }

    @Test void retryAfterFailureBetweenProviderAndSecurityConvergesDisabled() {
        doAnswer(invocation -> { throw new IllegalStateException("simulated audit failure"); })
                .doAnswer(invocation -> { linkExists.set(true); return link(); })
                .when(identities).createDisabled("machine-1", "PARTNER-1", "corr-1");
        assertThrows(IllegalStateException.class,
                () -> service.provisionDisabled("machine-1", "PARTNER-1", "corr-1"));
        assertTrue(keycloakExists.get());
        assertFalse(linkExists.get());

        var recovered = service.provisionDisabled("machine-1", "PARTNER-1", "corr-1");
        assertFalse(recovered.keycloakEnabled());
        assertFalse(recovered.machineAssociationEnabled());
        assertTrue(linkExists.get());
        verify(keycloak, times(2)).createDisabled("machine-1");
        // The real provider adapter ensures that re-invocation does not blindly duplicate POST.
    }

    @Test void repeatedCommandRemainsDisabled() {
        service.provisionDisabled("machine-1", "PARTNER-1", "corr-1");
        service.provisionDisabled("machine-1", "PARTNER-1", "corr-1");
        assertTrue(linkExists.get());
        verify(keycloak, never()).disable("machine-1");
    }

    @Test void conflictAfterSuccessCannotReassignPartner() {
        service.provisionDisabled("machine-1", "PARTNER-1", "corr-1");
        when(partners.isActivePartner("PARTNER-2")).thenReturn(true);
        assertThrows(IllegalStateException.class,
                () -> service.provisionDisabled("machine-1", "PARTNER-2", "corr-2"));
        verify(keycloak, times(1)).createDisabled("machine-1");
        verify(identities, never()).createDisabled("machine-1", "PARTNER-2", "corr-2");
    }
}
