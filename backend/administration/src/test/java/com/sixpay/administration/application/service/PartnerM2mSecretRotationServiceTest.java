package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.output.*;
import com.sixpay.administration.application.port.output.KeycloakM2mSecretRotationPort.SecretValue;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;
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

class PartnerM2mSecretRotationServiceTest {
    KeycloakM2mClientAdministrationPort clients = mock(KeycloakM2mClientAdministrationPort.class);
    KeycloakM2mSecretRotationPort keycloak = mock(KeycloakM2mSecretRotationPort.class);
    M2mRotationVaultPort vault = mock(M2mRotationVaultPort.class);
    M2mSecretRotationOperationPort operations = mock(M2mSecretRotationOperationPort.class);
    M2mEmergencyRevocationOperationPort revocations = mock(M2mEmergencyRevocationOperationPort.class);
    PartnerMachineIdentityManagementUseCase identities = mock(PartnerMachineIdentityManagementUseCase.class);
    PartnerProvisioningEligibilityPort partners = mock(PartnerProvisioningEligibilityPort.class);
    CurrentUserProvider users = mock(CurrentUserProvider.class);
    PartnerM2mSecretRotationService service = new PartnerM2mSecretRotationService(
            clients, keycloak, vault, operations, revocations, identities, partners, users);
    SecretValue old = new SecretValue("old-local");
    SecretValue fresh = new SecretValue("new-local");

    @BeforeEach void setup() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("admin", "admin", Set.of("ROLE_ADMIN")));
        when(partners.isActivePartner("P1")).thenReturn(true);
        when(identities.findAdministrative("machine-1")).thenReturn(Optional.of(new PartnerMachineIdentityAdministrationView(
                UUID.randomUUID(), "machine-1", "P1", true, null, null)));
        when(clients.isOwnedEnabledAndScopeRestricted("machine-1")).thenReturn(true);
        when(vault.current("machine-1", "P1")).thenReturn(old);
        when(vault.pending("machine-1", "P1", "corr")).thenReturn(fresh);
        when(keycloak.authenticates("machine-1", old)).thenReturn(true);
        when(keycloak.authenticates("machine-1", fresh)).thenReturn(true);
        when(keycloak.generate("machine-1")).thenReturn(fresh);
        when(operations.reserve("machine-1", "P1", "corr", "admin")).thenReturn(true);
    }

    @Test void coordinatedRotationUsesExactScopesAndKeepsClaimUntilAdoptionAndPromotion() {
        var coordination = mock(M2mLifecycleCoordinationService.class);
        var entitlements = mock(M2mEntitlementManagementUseCase.class);
        var scopes = Set.of("payment.read");
        when(entitlements.get("machine-1")).thenReturn(new M2mEntitlementManagementUseCase.PolicyView(
                "machine-1","P1",scopes,scopes,1,"CONFIRMED"));
        when(clients.isProjectionCompliant("machine-1",true,scopes)).thenReturn(true);
        when(keycloak.generate("machine-1",scopes)).thenReturn(fresh);
        var id = UUID.randomUUID();
        var reserved = new Operation(id,"machine-1","P1","corr","admin",Kind.ROTATION,State.RESERVED,0);
        var active = new Operation(id,"machine-1","P1","corr","admin",Kind.ROTATION,State.IN_FLIGHT,1);
        when(coordination.reserve("machine-1","P1","corr","admin",Kind.ROTATION)).thenReturn(Optional.of(reserved));
        when(coordination.transition(id,0,State.RESERVED,State.IN_FLIGHT)).thenReturn(active);
        when(coordination.find("machine-1","corr")).thenReturn(Optional.of(active));
        when(operations.load("machine-1","corr")).thenReturn(new M2mSecretRotationOperationPort.Operation(
                "machine-1","P1","corr","OVERLAP_CONFIRMED"));
        doAnswer(invocation -> { when(keycloak.authenticates("machine-1",old)).thenReturn(false); return null; })
                .when(keycloak).invalidatePrevious("machine-1",scopes);
        var coordinated = new PartnerM2mSecretRotationService(clients,keycloak,vault,operations,revocations,
                identities,partners,users,coordination,entitlements);
        assertEquals("OVERLAP_CONFIRMED",coordinated.start("machine-1","P1","corr").status());
        verify(coordination,never()).transition(id,1,State.IN_FLIGHT,State.COMPLETED);
        assertEquals("COMPLETED",coordinated.finalizeRotation("machine-1","P1","corr").status());
        var order = inOrder(coordination,keycloak,vault,operations);
        order.verify(coordination).transition(id,0,State.RESERVED,State.IN_FLIGHT);
        order.verify(keycloak).generate("machine-1",scopes);
        order.verify(vault).stage("machine-1","P1",fresh,"corr");
        order.verify(vault).requireAdopted("machine-1","P1","corr");
        order.verify(keycloak).invalidatePrevious("machine-1",scopes);
        order.verify(vault).promote("machine-1","P1","corr");
        order.verify(coordination).transition(id,1,State.IN_FLIGHT,State.COMPLETED);
        verify(keycloak,never()).generate("machine-1");
    }

    @Test void rejectsNonAdminBeforeAnyMutation() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("user", "user", Set.of()));
        assertThrows(AccessDeniedException.class, () -> service.start("machine-1", "P1", "corr"));
        verify(keycloak, never()).generate(anyString());
        verifyNoInteractions(operations);
    }

    @Test void failsClosedWhenVaultMissingBeforeKeycloakMutation() {
        doThrow(new IllegalStateException("Unavailable")).when(vault).requireReady("machine-1", "P1");
        assertThrows(IllegalStateException.class, () -> service.start("machine-1", "P1", "corr"));
        verifyNoInteractions(operations);
        verify(keycloak, never()).generate(anyString());
    }

    @Test void overlapIsConfirmedAfterVaultStageAndNoSecretIsReturned() {
        var result = service.start("machine-1", "P1", "corr");
        assertEquals("OVERLAP_CONFIRMED", result.status());
        assertFalse(result.toString().contains("new-local"));
        var order = inOrder(operations, keycloak, vault);
        order.verify(operations).transition("machine-1", "corr", "STARTED", "REMOTE_IN_FLIGHT");
        order.verify(keycloak).generate("machine-1");
        order.verify(operations).transition("machine-1", "corr", "REMOTE_IN_FLIGHT", "DELIVERY_IN_FLIGHT");
        order.verify(vault).stage("machine-1", "P1", fresh, "corr");
        order.verify(operations).transition("machine-1", "corr", "DELIVERY_IN_FLIGHT", "OVERLAP_CONFIRMED");
    }

    @Test void remoteTimeoutIsNeverRetriedOrMarkedComplete() {
        when(keycloak.generate("machine-1")).thenThrow(new IllegalStateException("unsafe-provider-message"));
        var ex = assertThrows(IllegalStateException.class, () -> service.start("machine-1", "P1", "corr"));
        assertFalse(ex.getMessage().contains("unsafe-provider-message"));
        verify(keycloak, times(1)).generate("machine-1");
        verify(operations, never()).transition(eq("machine-1"), eq("corr"), eq("DELIVERY_IN_FLIGHT"), eq("OVERLAP_CONFIRMED"));
    }

    @Test void revokedClientIsRejectedBeforeProviderMutation() {
        when(identities.isEmergencyRevoked("machine-1")).thenReturn(true);
        assertThrows(M2mSecretRotationConflictException.class, () -> service.start("machine-1", "P1", "corr"));
        verify(keycloak, never()).generate(anyString());
    }

    @Test void reservedEmergencyRevocationBlocksStartAndFinalization() {
        when(revocations.isReserved("machine-1")).thenReturn(true);
        assertThrows(M2mSecretRotationConflictException.class,
                () -> service.start("machine-1", "P1", "corr"));
        assertThrows(M2mSecretRotationConflictException.class,
                () -> service.finalizeRotation("machine-1", "P1", "corr"));
        verifyNoInteractions(vault, keycloak, operations);
    }

    @Test void revocationBetweenReservationAndGenerateStopsProviderWrite() {
        when(identities.isEmergencyRevoked("machine-1")).thenReturn(false, true);
        assertThrows(M2mSecretRotationUnresolvedException.class,
                () -> service.start("machine-1", "P1", "corr"));
        verify(operations).transition("machine-1", "corr", "STARTED", "REMOTE_IN_FLIGHT");
        verify(keycloak, never()).generate(anyString());
        verify(vault, never()).stage(anyString(), anyString(), any(), anyString());
        verify(operations, never()).transition(eq("machine-1"), eq("corr"),
                eq("DELIVERY_IN_FLIGHT"), eq("OVERLAP_CONFIRMED"));
    }

    @Test void revocationAfterVaultStagePreventsOverlapConfirmation() {
        when(identities.isEmergencyRevoked("machine-1")).thenReturn(false, false, true);
        assertThrows(M2mSecretRotationUnresolvedException.class,
                () -> service.start("machine-1", "P1", "corr"));
        verify(keycloak, times(1)).generate("machine-1");
        verify(vault).stage("machine-1", "P1", fresh, "corr");
        verify(operations).transition("machine-1", "corr", "REMOTE_IN_FLIGHT", "DELIVERY_IN_FLIGHT");
        verify(operations, never()).transition(eq("machine-1"), eq("corr"),
                eq("DELIVERY_IN_FLIGHT"), eq("OVERLAP_CONFIRMED"));
    }

    @Test void revocationBeforeFinalizationDeleteLeavesOperationUnresolved() {
        when(operations.load("machine-1", "corr")).thenReturn(new M2mSecretRotationOperationPort.Operation(
                "machine-1", "P1", "corr", "OVERLAP_CONFIRMED"));
        when(identities.isEmergencyRevoked("machine-1")).thenReturn(false, true);
        assertThrows(M2mSecretRotationUnresolvedException.class,
                () -> service.finalizeRotation("machine-1", "P1", "corr"));
        verify(vault).requireAdopted("machine-1", "P1", "corr");
        verify(operations).transition("machine-1", "corr", "OVERLAP_CONFIRMED", "FINALIZE_IN_FLIGHT");
        verify(keycloak, never()).invalidatePrevious(anyString());
        verify(vault, never()).promote(anyString(), anyString(), anyString());
        verify(operations, never()).transition(eq("machine-1"), eq("corr"),
                eq("FINALIZE_IN_FLIGHT"), eq("COMPLETED"));
    }

    @Test void finalizeRequiresPartnerAdoption() {
        when(operations.load("machine-1", "corr")).thenReturn(new M2mSecretRotationOperationPort.Operation(
                "machine-1", "P1", "corr", "OVERLAP_CONFIRMED"));
        doThrow(new IllegalStateException("No adoption")).when(vault).requireAdopted("machine-1", "P1", "corr");
        assertThrows(IllegalStateException.class, () -> service.finalizeRotation("machine-1", "P1", "corr"));
        verify(keycloak, never()).invalidatePrevious(anyString());
    }

    @Test void finalizeDoesNotRepeatDeleteOnUnknownOutcome() {
        when(operations.load("machine-1", "corr")).thenReturn(new M2mSecretRotationOperationPort.Operation(
                "machine-1", "P1", "corr", "OVERLAP_CONFIRMED"));
        doThrow(new IllegalStateException("timeout")).when(keycloak).invalidatePrevious("machine-1");
        assertThrows(IllegalStateException.class, () -> service.finalizeRotation("machine-1", "P1", "corr"));
        verify(keycloak, times(1)).invalidatePrevious("machine-1");
        verify(vault, never()).promote(anyString(), anyString(), anyString());
    }
}
