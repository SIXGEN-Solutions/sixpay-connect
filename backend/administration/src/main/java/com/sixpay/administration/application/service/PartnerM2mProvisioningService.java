package com.sixpay.administration.application.service;

import com.sixpay.administration.application.model.KeycloakM2mClientView;
import com.sixpay.administration.application.model.PartnerM2mProvisioningView;
import com.sixpay.administration.application.port.input.PartnerM2mProvisioningUseCase;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.administration.application.port.output.PartnerProvisioningEligibilityPort;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.springframework.security.access.AccessDeniedException;

import java.util.Objects;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;
import java.util.Set;

/**
 * PROV-3A disabled-only orchestration. No distributed transaction, no Payment grant.
 *
 * Keycloak OAuth2 clientId is the Security machineSubject: M2mJwtAuthenticationFilter
 * uses the verified JWT azp claim, not its service-account sub claim.
 * Every retry reads existing state through established module interfaces.
 */
public final class PartnerM2mProvisioningService implements PartnerM2mProvisioningUseCase {
    private final KeycloakM2mClientAdministrationPort keycloak;
    private final PartnerMachineIdentityManagementUseCase machineIdentities;
    private final PartnerProvisioningEligibilityPort partners;
    private final CurrentUserProvider users;
    private M2mLifecycleGuard lifecycle;
    private M2mEntitlementManagementUseCase entitlements;

    public PartnerM2mProvisioningService(KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase machineIdentities,
            PartnerProvisioningEligibilityPort partners, CurrentUserProvider users) {
        this.keycloak = Objects.requireNonNull(keycloak);
        this.machineIdentities = Objects.requireNonNull(machineIdentities);
        this.partners = Objects.requireNonNull(partners);
        this.users = Objects.requireNonNull(users);
    }

    public PartnerM2mProvisioningService(KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase machineIdentities, PartnerProvisioningEligibilityPort partners,
            CurrentUserProvider users, M2mLifecycleCoordinationService coordination,
            M2mEntitlementManagementUseCase entitlements) {
        this(keycloak, machineIdentities, partners, users);
        this.lifecycle = new M2mLifecycleGuard(coordination);
        this.entitlements = Objects.requireNonNull(entitlements);
    }

    @Override
    public PartnerM2mProvisioningView provisionDisabled(
            String rawClientId, String rawPartnerIdentifier, String rawCorrelationId) {
        // Fail before contacting Keycloak: never let an unauthorised caller mutate the provider.
        var actor = users.requireCurrentUser();
        if (!actor.hasAuthority("ROLE_ADMIN")) {
            throw new AccessDeniedException("ADMIN role required");
        }
        String clientId = require(rawClientId, "clientId", 128);
        String partnerIdentifier = require(rawPartnerIdentifier, "partnerIdentifier", 64);
        String correlationId = require(rawCorrelationId, "correlationId", 150);
        if (!clientId.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}")) {
            throw new IllegalArgumentException("Invalid clientId");
        }

        // Preflight before provider mutation. Security independently rechecks eligibility.
        if (!partners.isActivePartner(partnerIdentifier)) {
            throw new IllegalStateException("Partner is not active");
        }
        var before = machineIdentities.findAdministrative(clientId);
        if (before.isPresent()) {
            var link = before.orElseThrow();
            if (!partnerIdentifier.equals(link.partnerIdentifier())) {
                throw new IllegalStateException("Machine subject already associated with another partner");
            }
            if (link.enabled()) {
                throw new IllegalStateException("Machine association is already enabled");
            }
        }

        if (machineIdentities.isEmergencyRevoked(clientId))
            throw new IllegalStateException("Emergency-revoked client cannot be provisioned");

        if (lifecycle != null && before.isPresent()
                && !M2mLifecycleGuard.confirmedScopes(entitlements, clientId, partnerIdentifier).isEmpty())
            throw new IllegalStateException("Provisioning requires zero entitlements");
        Operation claim = lifecycle == null ? null : lifecycle.begin(clientId, partnerIdentifier, correlationId,
                actor.subject(), Kind.PROVISIONING, true);
        try {
        if (claim == null || claim.state() != State.COMPLETED) {
        if (claim != null) lifecycle.check(claim);
        // createDisabled checks existing client ownership and enabled=false, and reconciles
        // unknown remote POST outcomes by lookup without blind retry.
        KeycloakM2mClientView remote = keycloak.createDisabled(clientId);
        if (!clientId.equals(remote.clientId()) || remote.enabled() || !keycloak.isAudienceCompliant(clientId)) {
            throw new IllegalStateException("Keycloak client is not safely disabled");
        }

        // Existing Security use case owns ROLE_ADMIN, active Partner checks, audit,
        // idempotency, ownership conflicts and rollback on audit failure.
        if (claim != null) lifecycle.check(claim);
        PartnerMachineIdentityAdministrationView link = machineIdentities.createDisabled(
                clientId, partnerIdentifier, correlationId);
        if (!clientId.equals(link.machineSubject())
                || !partnerIdentifier.equals(link.partnerIdentifier()) || link.enabled()) {
            throw new IllegalStateException("Machine association is not safely disabled");
        }

        }
        // Read-after-write. If either resource cannot be verified as disabled, fail closed;
        // no rollback-by-enable, no distributed transaction and no Payment permissions.
        var confirmedRemote = keycloak.findExact(clientId)
                .orElseThrow(() -> new IllegalStateException("Keycloak client unavailable after provisioning"));
        var confirmedLink = machineIdentities.findAdministrative(clientId)
                .orElseThrow(() -> new IllegalStateException("Machine association unavailable after provisioning"));
        if (!clientId.equals(confirmedRemote.clientId()) || confirmedRemote.enabled()
                || !clientId.equals(confirmedLink.machineSubject())
                || !partnerIdentifier.equals(confirmedLink.partnerIdentifier())
                || confirmedLink.enabled() || machineIdentities.isEmergencyRevoked(clientId)
                || !keycloak.isAudienceCompliant(clientId)) {
            throw new IllegalStateException("Provisioning state verification failed");
        }
        if (claim != null) lifecycle.complete(claim);
        return new PartnerM2mProvisioningView(clientId, partnerIdentifier, false, false);
        } catch (RuntimeException ex) {
            if (claim != null) lifecycle.unresolved(claim);
            throw ex;
        }
    }

    private static String require(String raw, String name, int max) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        String value = raw.strip();
        if (value.length() > max || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid " + name);
        }
        return value;
    }
}
