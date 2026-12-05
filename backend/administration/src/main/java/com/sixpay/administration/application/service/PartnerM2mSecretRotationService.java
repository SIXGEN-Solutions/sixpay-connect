package com.sixpay.administration.application.service;

import com.sixpay.administration.application.model.PartnerM2mSecretRotationView;
import com.sixpay.administration.application.port.input.PartnerM2mSecretRotationUseCase;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.administration.application.port.output.KeycloakM2mSecretRotationPort;
import com.sixpay.administration.application.port.output.M2mEmergencyRevocationOperationPort;
import com.sixpay.administration.application.port.output.M2mRotationVaultPort;
import com.sixpay.administration.application.port.output.M2mSecretRotationOperationPort;
import com.sixpay.administration.application.port.output.PartnerProvisioningEligibilityPort;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.springframework.security.access.AccessDeniedException;
import java.util.Objects;

/** Fail-closed local rotation orchestration; NO credential in a response or persistence. */
public final class PartnerM2mSecretRotationService implements PartnerM2mSecretRotationUseCase {
    private final KeycloakM2mClientAdministrationPort clients;
    private final KeycloakM2mSecretRotationPort keycloak;
    private final M2mRotationVaultPort vault;
    private final M2mSecretRotationOperationPort operations;
    private final M2mEmergencyRevocationOperationPort revocations;
    private final PartnerMachineIdentityManagementUseCase identities;
    private final PartnerProvisioningEligibilityPort partners;
    private final CurrentUserProvider users;

    public PartnerM2mSecretRotationService(KeycloakM2mClientAdministrationPort clients,
            KeycloakM2mSecretRotationPort keycloak, M2mRotationVaultPort vault,
            M2mSecretRotationOperationPort operations, M2mEmergencyRevocationOperationPort revocations,
            PartnerMachineIdentityManagementUseCase identities, PartnerProvisioningEligibilityPort partners,
            CurrentUserProvider users) {
        this.clients = Objects.requireNonNull(clients);
        this.keycloak = Objects.requireNonNull(keycloak);
        this.vault = Objects.requireNonNull(vault);
        this.operations = Objects.requireNonNull(operations);
        this.revocations = Objects.requireNonNull(revocations);
        this.identities = Objects.requireNonNull(identities);
        this.partners = Objects.requireNonNull(partners);
        this.users = Objects.requireNonNull(users);
    }

    @Override public PartnerM2mSecretRotationView start(String rawClient, String rawPartner, String rawCorrelation) {
        String actor = adminActor();
        String client = require(rawClient, 128), partner = require(rawPartner, 64), correlation = require(rawCorrelation, 150);
        if (!client.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) throw new IllegalArgumentException("Invalid clientId");
        eligible(client, partner);
        // A missing or unapproved vault must fail BEFORE the first provider mutation.
        vault.requireReady(client, partner);
        var old = vault.current(client, partner);
        if (!keycloak.authenticates(client, old)) throw new M2mSecretRotationConflictException();
        if (!operations.reserve(client, partner, correlation, actor)) throw new M2mSecretRotationConflictException();

        // The in-flight marker commits BEFORE Keycloak's irreversible POST.
        operations.transition(client, correlation, "STARTED", "REMOTE_IN_FLIGHT");
        try {
            eligible(client, partner);
            var fresh = keycloak.generate(client); // Exactly one POST; NEVER retry unknown outcomes.
            if (old.value().equals(fresh.value())) throw new IllegalStateException("Provider did not rotate secret");
            if (!keycloak.authenticates(client, fresh) || !keycloak.authenticates(client, old))
                throw new IllegalStateException("Overlap not confirmed");
            operations.transition(client, correlation, "REMOTE_IN_FLIGHT", "DELIVERY_IN_FLIGHT");
            vault.stage(client, partner, fresh, correlation);
            eligible(client, partner);
            if (!keycloak.authenticates(client, fresh) || !keycloak.authenticates(client, old))
                throw new IllegalStateException("Overlap not confirmed after delivery");
            operations.transition(client, correlation, "DELIVERY_IN_FLIGHT", "OVERLAP_CONFIRMED");
            return new PartnerM2mSecretRotationView(client, partner, correlation, "OVERLAP_CONFIRMED");
        } catch (RuntimeException uncertain) {
            // Keep committed REMOTE_IN_FLIGHT/DELIVERY_IN_FLIGHT for MANUAL recovery.
            // Never serialize or chain the provider/vault error: it may contain a credential.
            throw new M2mSecretRotationUnresolvedException();
        }
    }

    @Override public PartnerM2mSecretRotationView finalizeRotation(String rawClient, String rawPartner, String rawCorrelation) {
        adminActor();
        String client = require(rawClient, 128), partner = require(rawPartner, 64), correlation = require(rawCorrelation, 150);
        eligible(client, partner);
        var op = operations.load(client, correlation);
        if (!partner.equals(op.partnerIdentifier()) || !correlation.equals(op.correlationId())
                || !"OVERLAP_CONFIRMED".equals(op.status())) throw new M2mSecretRotationConflictException();
        vault.requireReady(client, partner);
        vault.requireAdopted(client, partner, correlation); // Provider token proof alone is NOT partner adoption.
        var old = vault.current(client, partner);
        var fresh = vault.pending(client, partner, correlation);
        if (old.value().equals(fresh.value()) || !keycloak.authenticates(client, old)
                || !keycloak.authenticates(client, fresh)) throw new M2mSecretRotationConflictException();

        operations.transition(client, correlation, "OVERLAP_CONFIRMED", "FINALIZE_IN_FLIGHT");
        try {
            eligible(client, partner);
            keycloak.invalidatePrevious(client); // Exactly one DELETE, no blind retry.
            if (keycloak.authenticates(client, old) || !keycloak.authenticates(client, fresh))
                throw new IllegalStateException("Provider finalization unconfirmed");
            vault.promote(client, partner, correlation);
            operations.transition(client, correlation, "FINALIZE_IN_FLIGHT", "COMPLETED");
            return new PartnerM2mSecretRotationView(client, partner, correlation, "COMPLETED");
        } catch (RuntimeException uncertain) {
            throw new M2mSecretRotationUnresolvedException();
        }
    }

    private void eligible(String client, String partner) {
        if (!partners.isActivePartner(partner) || revocations.isReserved(client)
                || identities.isEmergencyRevoked(client)) throw new M2mSecretRotationConflictException();
        var link = identities.findAdministrative(client).orElseThrow(M2mSecretRotationConflictException::new);
        if (!link.enabled() || !partner.equals(link.partnerIdentifier())
                || !clients.isOwnedEnabledAndScopeRestricted(client)) throw new M2mSecretRotationConflictException();
    }

    private String adminActor() {
        var user = users.requireCurrentUser();
        if (!user.hasAuthority("ROLE_ADMIN")) throw new AccessDeniedException("ADMIN required");
        return require(user.subject(), 150);
    }

    private static String require(String value, int max) {
        if (value == null || value.isBlank() || value.strip().length() > max
                || value.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Invalid rotation request");
        return value.strip();
    }
}
