package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.input.PartnerM2mRecoveryAssessmentUseCase;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.administration.application.port.output.M2mActivationOperationPort;
import com.sixpay.administration.application.port.output.PartnerProvisioningEligibilityPort;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.springframework.security.access.AccessDeniedException;

import java.util.Objects;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;

import static com.sixpay.administration.application.port.input.PartnerM2mRecoveryAssessmentUseCase.Disposition;
import static com.sixpay.administration.application.port.input.PartnerM2mRecoveryAssessmentUseCase.ResourceState;

/**
 * Read-only evidence collection for a human operator investigating an interrupted
 * activation. This component cannot transition an operation, mutate Security,
 * enable a Keycloak client, or assert that the Security audit was verified.
 *
 * It does not create an HTTP API, expose a new permission or approve deployment.
 */
public final class PartnerM2mRecoveryAssessmentService implements PartnerM2mRecoveryAssessmentUseCase {
    private final KeycloakM2mClientAdministrationPort keycloak;
    private final PartnerMachineIdentityManagementUseCase identities;
    private final PartnerProvisioningEligibilityPort partners;
    private final CurrentUserProvider users;
    private final M2mActivationOperationPort operations;
    private M2mEntitlementManagementUseCase entitlements;

    public PartnerM2mRecoveryAssessmentService(KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase identities, PartnerProvisioningEligibilityPort partners,
            CurrentUserProvider users, M2mActivationOperationPort operations) {
        this.keycloak = Objects.requireNonNull(keycloak);
        this.identities = Objects.requireNonNull(identities);
        this.partners = Objects.requireNonNull(partners);
        this.users = Objects.requireNonNull(users);
        this.operations = Objects.requireNonNull(operations);
    }

    public PartnerM2mRecoveryAssessmentService(KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase identities, PartnerProvisioningEligibilityPort partners,
            CurrentUserProvider users, M2mActivationOperationPort operations,
            M2mEntitlementManagementUseCase entitlements) {
        this(keycloak, identities, partners, users, operations);
        this.entitlements = Objects.requireNonNull(entitlements);
    }

    @Override
    public Assessment assess(String rawClient, String rawPartner, String rawCorrelation) {
        var user = users.requireCurrentUser();
        if (!user.hasAuthority("ROLE_ADMIN")) {
            throw new AccessDeniedException("ADMIN required");
        }
        String client = required(rawClient, 128);
        String partner = required(rawPartner, 64);
        String correlation = required(rawCorrelation, 150);
        if (!client.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) {
            throw new IllegalArgumentException("Invalid clientId");
        }

        // Verify all local ownership and correlation evidence before contacting
        // Keycloak. No reserve() call: even a first-time assessment is read-only.
        var operation = operations.load(client);
        if (!client.equals(operation.clientId())
                || !partner.equals(operation.partnerIdentifier())
                || !correlation.equals(operation.correlationId())) {
            throw new IllegalStateException("Activation operation ownership mismatch");
        }
        var link = identities.findAdministrative(client)
                .orElseThrow(() -> new IllegalStateException("Machine association missing"));
        if (!client.equals(link.machineSubject()) || !partner.equals(link.partnerIdentifier())) {
            throw new IllegalStateException("Machine association ownership mismatch");
        }
        ResourceState security = link.enabled() ? ResourceState.ENABLED : ResourceState.DISABLED;
        if (!partners.isActivePartner(partner)) {
            return new Assessment(operation.status(), ResourceState.NOT_CHECKED,
                    security, Disposition.PARTNER_INACTIVE);
        }

        // Catch only provider lookup failures. An identity mismatch returned by
        // the provider is an integrity violation, not a provider outage.
        final java.util.Optional<com.sixpay.administration.application.model.KeycloakM2mClientView> found;
        try {
            found = java.util.Objects.requireNonNull(keycloak.findExact(client),
                    "Keycloak lookup returned null");
        } catch (RuntimeException failure) {
            return new Assessment(operation.status(), ResourceState.UNAVAILABLE,
                    security, Disposition.KEYCLOAK_UNAVAILABLE);
        }
        ResourceState remote;
        if (found.isEmpty()) {
            remote = ResourceState.MISSING;
        } else if (!client.equals(found.orElseThrow().clientId())) {
            // Fail closed: do not silently reinterpret a wrong identity as a timeout.
            throw new IllegalStateException("Keycloak identity mismatch");
        } else {
            remote = found.orElseThrow().enabled() ? ResourceState.ENABLED : ResourceState.DISABLED;
        }

        Disposition disposition;
        if (remote == ResourceState.MISSING) {
            disposition = Disposition.KEYCLOAK_MISSING;
        } else if (remote != ResourceState.ENABLED || security != ResourceState.ENABLED
                || identities.isEmergencyRevoked(client) || !projectionCompliant(client, partner)) {
            disposition = Disposition.RESOURCE_DIVERGENCE;
        } else {
            // Both enabled is NOT proof that the Security audit committed or
            // that an earlier worker finished. A human must inspect audit evidence.
            disposition = Disposition.BOTH_ENABLED_AUDIT_UNVERIFIED;
        }
        return new Assessment(operation.status(), remote, security, disposition);
    }

    private boolean projectionCompliant(String client, String partner) {
        if (entitlements == null) return keycloak.isAudienceCompliant(client);
        try {
            return keycloak.isProjectionCompliant(client, true,
                    M2mLifecycleGuard.confirmedScopes(entitlements, client, partner));
        } catch (RuntimeException uncertain) { return false; }
    }

    private static String required(String value, int maximumLength) {
        if (value == null || value.isBlank() || value.strip().length() > maximumLength
                || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Invalid recovery assessment input");
        }
        return value.strip();
    }
}
