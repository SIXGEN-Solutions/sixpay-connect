package com.sixpay.administration.application.service;

import com.sixpay.administration.application.model.PartnerM2mActivationView;
import com.sixpay.administration.application.port.input.PartnerM2mActivationUseCase;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.administration.application.port.output.M2mActivationOperationPort;
import com.sixpay.administration.application.port.output.PartnerProvisioningEligibilityPort;
import com.sixpay.administration.infrastructure.keycloak.KeycloakM2mAdminException;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.springframework.security.access.AccessDeniedException;

/** PROV-4B local-only. Durable fail-closed orchestration, no distributed transaction. */
public final class PartnerM2mActivationService implements PartnerM2mActivationUseCase {
    private final KeycloakM2mClientAdministrationPort keycloak;
    private final PartnerMachineIdentityManagementUseCase identities;
    private final PartnerProvisioningEligibilityPort partners;
    private final CurrentUserProvider users;
    private final M2mActivationOperationPort operations;

    public PartnerM2mActivationService(KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase identities, PartnerProvisioningEligibilityPort partners,
            CurrentUserProvider users, M2mActivationOperationPort operations) {
        this.keycloak = keycloak; this.identities = identities; this.partners = partners;
        this.users = users; this.operations = operations;
    }

    @Override public PartnerM2mActivationView activate(String rawClient, String rawPartner, String rawCorrelation) {
        var user = users.requireCurrentUser();
        if (!user.hasAuthority("ROLE_ADMIN")) throw new AccessDeniedException("ADMIN required");
        String actor = required(user.subject(), 150), client = required(rawClient, 128);
        String partner = required(rawPartner, 64), correlation = required(rawCorrelation, 150);
        if (!client.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) throw new IllegalArgumentException("Invalid clientId");
        if (!partners.isActivePartner(partner)) throw new IllegalStateException("Partner not active");
        var existing = identities.findAdministrative(client).orElseThrow(() -> new IllegalStateException("Machine missing"));
        if (!partner.equals(existing.partnerIdentifier())) throw new IllegalStateException("Machine owned by different partner");
        boolean created = operations.reserve(client, partner, correlation, actor);
        var op = operations.load(client);
        if (!partner.equals(op.partnerIdentifier()) || !correlation.equals(op.correlationId()))
            throw new IllegalStateException("Concurrent or conflicting M2M activation");
        if ("COMPLETED".equals(op.status())) return confirmed(client, partner);
        if (created || "STARTED".equals(op.status())) {
            // Crash in STARTED may have occurred after provider PUT. Never blindly re-issue.
            var before = keycloak.findExact(client).orElseThrow(() -> new IllegalStateException("Keycloak client missing"));
            if (!created && !before.enabled()) {
                operations.transition(client, correlation, "STARTED", "UNKNOWN");
                throw new IllegalStateException("Activation requires operator reconciliation");
            }
            if (!created && before.enabled()) {
                operations.transition(client, correlation, "STARTED", "REMOTE_CONFIRMED");
            } else {
                if (before.enabled() || existing.enabled()) throw new IllegalStateException("Identity not disabled");
                try {
                    var enabled = keycloak.enable(client);
                    if (!enabled.enabled()) throw new IllegalStateException("Remote activation not confirmed");
                } catch (RuntimeException exception) {
                    operations.transition(client, correlation, "STARTED", "UNKNOWN");
                    throw exception;
                }
                operations.transition(client, correlation, "STARTED", "REMOTE_CONFIRMED");
            }
        }
        op = operations.load(client);
        if ("UNKNOWN".equals(op.status())) {
            // Unknown result: read only. A disabled remote identity requires operator action.
            var remote = keycloak.findExact(client).orElseThrow(() -> new IllegalStateException("Keycloak unavailable"));
            if (!remote.enabled()) throw new IllegalStateException("Unresolved remote activation state");
            operations.transition(client, correlation, "UNKNOWN", "REMOTE_CONFIRMED");
        }
        if (!partners.isActivePartner(partner)) throw new IllegalStateException("Partner no longer active");
        var remote = keycloak.findExact(client).orElseThrow(() -> new IllegalStateException("Keycloak unavailable"));
        if (!remote.enabled()) throw new IllegalStateException("Remote activation not confirmed");
        identities.enable(client, partner, correlation);
        var result = confirmed(client, partner);
        operations.transition(client, correlation, "REMOTE_CONFIRMED", "COMPLETED");
        return result;
    }

    private PartnerM2mActivationView confirmed(String client, String partner) {
        if (!partners.isActivePartner(partner)) throw new IllegalStateException("Partner not active");
        var kc = keycloak.findExact(client).orElseThrow(() -> new IllegalStateException("Keycloak not found"));
        var link = identities.findAdministrative(client).orElseThrow(() -> new IllegalStateException("Association not found"));
        if (!kc.enabled() || !link.enabled() || !partner.equals(link.partnerIdentifier()))
            throw new IllegalStateException("Activation not confirmed");
        return new PartnerM2mActivationView(client, partner, true, true);
    }

    private static String required(String s, int max) {
        if (s == null || s.isBlank() || s.strip().length() > max
                || s.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Invalid request");
        return s.strip();
    }
}
