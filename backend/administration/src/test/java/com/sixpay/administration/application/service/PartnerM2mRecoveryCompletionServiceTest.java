package com.sixpay.administration.application.service;

import com.sixpay.administration.application.model.KeycloakM2mClientView;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.administration.application.port.output.M2mActivationOperationPort;
import com.sixpay.administration.application.port.output.PartnerProvisioningEligibilityPort;
import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.application.port.input.PartnerM2mActivationAuditEvidenceQuery;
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

class PartnerM2mRecoveryCompletionServiceTest {
    private static final String CLIENT = "machine-1", PARTNER = "PARTNER-1", CORR = "corr-1";
    final KeycloakM2mClientAdministrationPort kc = mock(KeycloakM2mClientAdministrationPort.class);
    final PartnerMachineIdentityManagementUseCase security = mock(PartnerMachineIdentityManagementUseCase.class);
    final PartnerProvisioningEligibilityPort partners = mock(PartnerProvisioningEligibilityPort.class);
    final CurrentUserProvider users = mock(CurrentUserProvider.class);
    final M2mActivationOperationPort operations = mock(M2mActivationOperationPort.class);
    final PartnerM2mActivationAuditEvidenceQuery audit = mock(PartnerM2mActivationAuditEvidenceQuery.class);
    final PartnerM2mRecoveryCompletionService service = new PartnerM2mRecoveryCompletionService(
            kc, security, partners, users, operations, audit);

    @BeforeEach void setup() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("operator", "operator", Set.of("ROLE_ADMIN")));
        when(operations.load(CLIENT)).thenReturn(new M2mActivationOperationPort.Operation(CLIENT, PARTNER, CORR, "original-admin", "SECURITY_IN_FLIGHT"));
        when(partners.isActivePartner(PARTNER)).thenReturn(true);
        when(operations.claimRecovery(CLIENT, PARTNER, CORR, "SECURITY_IN_FLIGHT", "operator")).thenReturn(true);
        when(kc.findExact(CLIENT)).thenReturn(Optional.of(new KeycloakM2mClientView(CLIENT, true)));
        when(kc.isOwnedEnabledAndScopeRestricted(CLIENT)).thenReturn(true);
        when(kc.isAudienceCompliant(CLIENT)).thenReturn(true);
        when(security.findAdministrative(CLIENT)).thenReturn(Optional.of(new PartnerMachineIdentityAdministrationView(
                UUID.randomUUID(), CLIENT, PARTNER, true, null, null)));
        when(audit.hasCommittedEnable(CLIENT, PARTNER, CORR, "original-admin")).thenReturn(true);
    }
    private void noResourceWrites() {
        verify(kc, never()).enable(anyString());
        verify(kc, never()).disable(anyString());
        verify(security, never()).enable(anyString(), anyString(), anyString());
        verify(security, never()).disable(anyString(), anyString());
    }
    @Test void completeWithVerifiedAuditAndQuiescence() {
        var result = service.complete(CLIENT, PARTNER, CORR, "SECURITY_IN_FLIGHT", true);
        assertTrue(result.keycloakEnabled());
        assertTrue(result.machineAssociationEnabled());
        verify(operations).transition(CLIENT, CORR, "RECOVERY_IN_FLIGHT", "COMPLETED");
        noResourceWrites();
    }
    @Test void neverClaimWithoutOperatorConfirmation() {
        assertThrows(IllegalStateException.class, () -> service.complete(CLIENT, PARTNER, CORR, "SECURITY_IN_FLIGHT", false));
        verify(operations, never()).claimRecovery(anyString(), anyString(), anyString(), anyString(), anyString());
        noResourceWrites();
    }
    @Test void unverifiedAuditCannotComplete() {
        when(audit.hasCommittedEnable(CLIENT, PARTNER, CORR, "original-admin")).thenReturn(false);
        assertThrows(IllegalStateException.class, () -> service.complete(CLIENT, PARTNER, CORR, "SECURITY_IN_FLIGHT", true));
        verify(operations, never()).transition(anyString(), anyString(), anyString(), anyString());
        noResourceWrites();
    }
    @Test void failedClaimNeverContactsResources() {
        when(operations.claimRecovery(CLIENT, PARTNER, CORR, "SECURITY_IN_FLIGHT", "operator")).thenReturn(false);
        assertThrows(IllegalStateException.class, () -> service.complete(CLIENT, PARTNER, CORR, "SECURITY_IN_FLIGHT", true));
        verifyNoInteractions(kc, audit);
        noResourceWrites();
    }
    @Test void foreignCorrelationRejectedBeforeClaim() {
        assertThrows(IllegalStateException.class, () -> service.complete(CLIENT, PARTNER, "other", "SECURITY_IN_FLIGHT", true));
        verify(operations, never()).claimRecovery(anyString(), anyString(), anyString(), anyString(), anyString());
        noResourceWrites();
    }
    @Test void nonAdminRejected() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("viewer", "viewer", Set.of("ROLE_USER")));
        assertThrows(AccessDeniedException.class, () -> service.complete(CLIENT, PARTNER, CORR, "SECURITY_IN_FLIGHT", true));
        verifyNoInteractions(kc, audit, operations);
    }
}
