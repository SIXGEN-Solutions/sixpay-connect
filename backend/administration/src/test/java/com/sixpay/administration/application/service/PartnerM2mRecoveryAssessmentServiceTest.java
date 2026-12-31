package com.sixpay.administration.application.service;

import com.sixpay.administration.application.model.KeycloakM2mClientView;
import com.sixpay.administration.application.port.input.PartnerM2mRecoveryAssessmentUseCase.Disposition;
import com.sixpay.administration.application.port.input.PartnerM2mRecoveryAssessmentUseCase.ResourceState;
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

class PartnerM2mRecoveryAssessmentServiceTest {
    private static final String CLIENT = "machine-1";
    private static final String PARTNER = "PARTNER-1";
    private static final String CORRELATION = "corr-1";
    KeycloakM2mClientAdministrationPort keycloak = mock(KeycloakM2mClientAdministrationPort.class);
    PartnerMachineIdentityManagementUseCase identities = mock(PartnerMachineIdentityManagementUseCase.class);
    PartnerProvisioningEligibilityPort partners = mock(PartnerProvisioningEligibilityPort.class);
    CurrentUserProvider users = mock(CurrentUserProvider.class);
    M2mActivationOperationPort operations = mock(M2mActivationOperationPort.class);
    PartnerM2mRecoveryAssessmentService service = new PartnerM2mRecoveryAssessmentService(
            keycloak, identities, partners, users, operations);

    private static PartnerMachineIdentityAdministrationView link(boolean enabled) {
        return new PartnerMachineIdentityAdministrationView(UUID.randomUUID(), CLIENT, PARTNER,
                enabled, null, null);
    }

    @BeforeEach void setup() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("admin", "admin", Set.of("ROLE_ADMIN")));
        when(operations.load(CLIENT)).thenReturn(new M2mActivationOperationPort.Operation(
                CLIENT, PARTNER, CORRELATION, "admin", "SECURITY_IN_FLIGHT"));
        when(identities.findAdministrative(CLIENT)).thenReturn(Optional.of(link(false)));
        when(partners.isActivePartner(PARTNER)).thenReturn(true);
        when(keycloak.isAudienceCompliant(CLIENT)).thenReturn(true);
        when(keycloak.findExact(CLIENT)).thenReturn(Optional.of(new KeycloakM2mClientView(CLIENT, true)));
    }

    private void assertNeverMutates() {
        verify(operations, never()).reserve(anyString(), anyString(), anyString(), anyString());
        verify(operations, never()).transition(anyString(), anyString(), anyString(), anyString());
        verify(keycloak, never()).enable(anyString());
        verify(keycloak, never()).disable(anyString());
        verify(keycloak, never()).createDisabled(anyString());
        verify(identities, never()).enable(anyString(), anyString(), anyString());
        verify(identities, never()).disable(anyString(), anyString());
        verify(identities, never()).createDisabled(anyString(), anyString(), anyString());
    }

    @Test void activeKeycloakButInactiveSecurityRequiresOperator() {
        var result = service.assess(CLIENT, PARTNER, CORRELATION);
        assertEquals(Disposition.RESOURCE_DIVERGENCE, result.disposition());
        assertEquals(ResourceState.ENABLED, result.keycloakState());
        assertEquals(ResourceState.DISABLED, result.securityState());
        assertTrue(result.requiresOperatorReview());
        assertNeverMutates();
    }

    @Test void bothEnabledCannotProveAuditOrCompleteOperation() {
        when(identities.findAdministrative(CLIENT)).thenReturn(Optional.of(link(true)));
        var result = service.assess(CLIENT, PARTNER, CORRELATION);
        assertEquals(Disposition.BOTH_ENABLED_AUDIT_UNVERIFIED, result.disposition());
        assertEquals("SECURITY_IN_FLIGHT", result.operationStatus());
        assertTrue(result.requiresOperatorReview());
        assertNeverMutates();
    }

    @Test void historicalUnknownRequiresReviewEvenIfBothResourcesEnabled() {
        when(operations.load(CLIENT)).thenReturn(new M2mActivationOperationPort.Operation(
                CLIENT, PARTNER, CORRELATION, "admin", "UNKNOWN"));
        when(identities.findAdministrative(CLIENT)).thenReturn(Optional.of(link(true)));
        var result = service.assess(CLIENT, PARTNER, CORRELATION);
        assertEquals("UNKNOWN", result.operationStatus());
        assertEquals(Disposition.BOTH_ENABLED_AUDIT_UNVERIFIED, result.disposition());
        assertNeverMutates();
    }

    @Test void providerFailureProducesNoFalsePositive() {
        when(keycloak.findExact(CLIENT)).thenThrow(new IllegalStateException("network unavailable"));
        var result = service.assess(CLIENT, PARTNER, CORRELATION);
        assertEquals(Disposition.KEYCLOAK_UNAVAILABLE, result.disposition());
        assertEquals(ResourceState.UNAVAILABLE, result.keycloakState());
        assertTrue(result.requiresOperatorReview());
        assertNeverMutates();
    }

    @Test void mismatchedKeycloakIdentityFailsClosedInsteadOfBeingReportedUnavailable() {
        when(keycloak.findExact(CLIENT)).thenReturn(Optional.of(
                new KeycloakM2mClientView("other-machine", true)));
        var exception = assertThrows(IllegalStateException.class,
                () -> service.assess(CLIENT, PARTNER, CORRELATION));
        assertEquals("Keycloak identity mismatch", exception.getMessage());
        assertNeverMutates();
    }

    @Test void nullKeycloakResultIsNeverTreatedAsPositiveVerification() {
        when(keycloak.findExact(CLIENT)).thenReturn(null);
        var result = service.assess(CLIENT, PARTNER, CORRELATION);
        assertEquals(Disposition.KEYCLOAK_UNAVAILABLE, result.disposition());
        assertEquals(ResourceState.UNAVAILABLE, result.keycloakState());
        assertNeverMutates();
    }

    @Test void missingRemoteProducesNoFalsePositive() {
        when(keycloak.findExact(CLIENT)).thenReturn(Optional.empty());
        var result = service.assess(CLIENT, PARTNER, CORRELATION);
        assertEquals(Disposition.KEYCLOAK_MISSING, result.disposition());
        assertNeverMutates();
    }

    @Test void inactivePartnerDoesNotContactKeycloak() {
        when(partners.isActivePartner(PARTNER)).thenReturn(false);
        var result = service.assess(CLIENT, PARTNER, CORRELATION);
        assertEquals(Disposition.PARTNER_INACTIVE, result.disposition());
        assertEquals(ResourceState.NOT_CHECKED, result.keycloakState());
        verifyNoInteractions(keycloak);
        assertNeverMutates();
    }

    @Test void differentCorrelationFailsBeforeProviderContact() {
        assertThrows(IllegalStateException.class, () -> service.assess(CLIENT, PARTNER, "other-corr"));
        verifyNoInteractions(keycloak);
        assertNeverMutates();
    }

    @Test void differentPartnerFailsBeforeProviderContact() {
        assertThrows(IllegalStateException.class, () -> service.assess(CLIENT, "OTHER", CORRELATION));
        verifyNoInteractions(keycloak);
        assertNeverMutates();
    }

    @Test void nonAdminCannotAccessEvidence() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("user", "user", Set.of("ROLE_USER")));
        assertThrows(AccessDeniedException.class, () -> service.assess(CLIENT, PARTNER, CORRELATION));
        verifyNoInteractions(keycloak, operations, identities, partners);
        assertNeverMutates();
    }
}
