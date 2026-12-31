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
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;
import java.util.Set;
import java.util.Objects;

/** PROV-4B local-only. Durable fail-closed orchestration, no distributed transaction. */
public final class PartnerM2mActivationService implements PartnerM2mActivationUseCase {
    private final KeycloakM2mClientAdministrationPort keycloak;
    private final PartnerMachineIdentityManagementUseCase identities;
    private final PartnerProvisioningEligibilityPort partners;
    private final CurrentUserProvider users;
    private final M2mActivationOperationPort operations;
    private M2mLifecycleGuard lifecycle;
    private M2mEntitlementManagementUseCase entitlements;

    public PartnerM2mActivationService(KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase identities, PartnerProvisioningEligibilityPort partners,
            CurrentUserProvider users, M2mActivationOperationPort operations) {
        this.keycloak = keycloak; this.identities = identities; this.partners = partners;
        this.users = users; this.operations = operations;
    }

    public PartnerM2mActivationService(KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase identities, PartnerProvisioningEligibilityPort partners,
            CurrentUserProvider users, M2mActivationOperationPort operations,
            M2mLifecycleCoordinationService coordination, M2mEntitlementManagementUseCase entitlements) {
        this(keycloak, identities, partners, users, operations);
        this.lifecycle = new M2mLifecycleGuard(coordination);
        this.entitlements = Objects.requireNonNull(entitlements);
    }

    @Override public PartnerM2mActivationView activate(String rawClient, String rawPartner, String rawCorrelation) {
        var user = users.requireCurrentUser();
        if (!user.hasAuthority("ROLE_ADMIN")) throw new AccessDeniedException("ADMIN required");
        String actor = required(user.subject(), 150), client = required(rawClient, 128);
        String partner = required(rawPartner, 64), correlation = required(rawCorrelation, 150);
        if (!client.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) throw new IllegalArgumentException("Invalid clientId");
        if (!partners.isActivePartner(partner)) throw new IllegalStateException("Partner not active");
        var existing = identities.findAdministrative(client)
                .orElseThrow(() -> new IllegalStateException("Machine missing"));
        if (!partner.equals(existing.partnerIdentifier()))
            throw new IllegalStateException("Machine owned by different partner");

        if (identities.isEmergencyRevoked(client))
            throw new IllegalStateException("Emergency-revoked client cannot be activated");

        if (entitlements != null) M2mLifecycleGuard.confirmedScopes(entitlements, client, partner);
        Operation claim = lifecycle == null ? null : lifecycle.begin(client, partner, correlation, actor, Kind.ACTIVATION, true);
        try {
        Set<String> scopes = entitlements == null ? Set.of() : M2mLifecycleGuard.confirmedScopes(entitlements, client, partner);
        if (claim != null && claim.state() == State.COMPLETED) {
            var result = confirmed(client, partner);
            lifecycle.check(claim);
            return result;
        }
        // A unique client_id protects against a different correlation. A repeated
        // correlation must never start a second remote mutation while one is in flight.
        operations.reserve(client, partner, correlation, actor);
        var op = operations.load(client);
        if (!partner.equals(op.partnerIdentifier()) || !correlation.equals(op.correlationId()))
            throw new IllegalStateException("Concurrent or conflicting M2M activation");
        if ("COMPLETED".equals(op.status())) {
            var result = confirmed(client, partner);
            if (claim != null) lifecycle.complete(claim);
            return result;
        }

        if ("STARTED".equals(op.status())) {
            // The durable claim is committed before ANY provider mutation.
            // A concurrent caller loses the compare-and-set and cannot call Keycloak.
            operations.transition(client, correlation, "STARTED", "REMOTE_IN_FLIGHT");
            try {
                var currentLink = identities.findAdministrative(client)
                        .orElseThrow(() -> new IllegalStateException("Machine missing"));
                if (currentLink.enabled() || !partner.equals(currentLink.partnerIdentifier())
                        || !partners.isActivePartner(partner))
                    throw new IllegalStateException("Identity not eligible for activation");
                var before = keycloak.findExact(client)
                        .orElseThrow(() -> new IllegalStateException("Keycloak client missing"));
                if (before.enabled()) throw new IllegalStateException("Keycloak client already enabled");
                if (!projectionCompliant(client, false, scopes))
                    throw new IllegalStateException("Keycloak audience not confirmed");
                if (claim != null) lifecycle.check(claim);
                var enabled = lifecycle == null ? keycloak.enable(client) : keycloak.enable(client, scopes);
                if (!enabled.enabled() || !client.equals(enabled.clientId()))
                    throw new IllegalStateException("Remote activation not confirmed");
                var verified = keycloak.findExact(client)
                        .orElseThrow(() -> new IllegalStateException("Keycloak unavailable"));
                if (!verified.enabled() || !client.equals(verified.clientId()))
                    throw new IllegalStateException("Remote activation verification failed");
                operations.transition(client, correlation, "REMOTE_IN_FLIGHT", "REMOTE_CONFIRMED");
            } catch (RuntimeException failure) {
                // The provider might have processed a request that timed out.
                // This is NOT a retry; the next caller may only verify state.
                operations.transition(client, correlation, "REMOTE_IN_FLIGHT", "UNKNOWN");
                throw failure;
            }
        }

        op = operations.load(client);
        if ("UNKNOWN".equals(op.status())) {
            // Historical UNKNOWN records do not persist the failing phase.
            // Keycloak enabled=true alone is insufficient to prove whether the
            // Security transaction and its audit committed. Fail closed instead
            // of acquiring another Security claim from an ambiguous outcome.
            // A phase-aware operator recovery requires a separately approved workflow.
            throw new IllegalStateException("Ambiguous activation outcome; operator reconciliation required");
        }

        op = operations.load(client);
        if ("REMOTE_IN_FLIGHT".equals(op.status()) || "SECURITY_IN_FLIGHT".equals(op.status())) {
            // Crash / concurrent request: never steal an in-flight claim.
            // An operator must establish that the previous worker is stopped.
            throw new IllegalStateException("Activation in progress or interrupted; operator review required");
        }
        if (!"REMOTE_CONFIRMED".equals(op.status()))
            throw new IllegalStateException("Unexpected activation operation state");

        // Acquire exclusive Security-phase ownership. A second request cannot
        // perform an overlapping Security mutation or publish a false completion.
        operations.transition(client, correlation, "REMOTE_CONFIRMED", "SECURITY_IN_FLIGHT");
        try {
            if (!partners.isActivePartner(partner))
                throw new IllegalStateException("Partner no longer active");
            var remote = keycloak.findExact(client)
                    .orElseThrow(() -> new IllegalStateException("Keycloak unavailable"));
            if (!remote.enabled() || !client.equals(remote.clientId()) || !projectionCompliant(client, true, scopes))
                throw new IllegalStateException("Remote activation not confirmed");
            var link = identities.findAdministrative(client)
                    .orElseThrow(() -> new IllegalStateException("Association not found"));
            if (!partner.equals(link.partnerIdentifier()))
                throw new IllegalStateException("Machine owned by different partner");
            // Extra check; Security also enforces this under its row lock.
            if (identities.isEmergencyRevoked(client))
                throw new IllegalStateException("Emergency-revoked client cannot be activated");
            // Security owns eligibility, row lock and audit in its transaction.
            if (claim != null) lifecycle.check(claim);
            if (entitlements != null && !scopes.equals(M2mLifecycleGuard.confirmedScopes(entitlements, client, partner)))
                throw new IllegalStateException("Entitlement policy changed");
            identities.enable(client, partner, correlation);
            var result = confirmed(client, partner);
            operations.transition(client, correlation, "SECURITY_IN_FLIGHT", "COMPLETED");
            if (claim != null) lifecycle.complete(claim);
            return result;
        } catch (RuntimeException failure) {
            // Security may already have committed its association and audit.
            // Retain SECURITY_IN_FLIGHT as the durable marker of the uncertain
            // phase. An operator must verify Security and Keycloak independently;
            // do not rewrite it to the phase-ambiguous legacy UNKNOWN status.
            throw failure;
        }
        } catch (RuntimeException failure) {
            if (claim != null) lifecycle.unresolved(claim);
            throw failure;
        }
    }

    private boolean projectionCompliant(String client, boolean enabled, Set<String> scopes) {
        return lifecycle == null ? keycloak.isAudienceCompliant(client) : keycloak.isProjectionCompliant(client, enabled, scopes);
    }

    private PartnerM2mActivationView confirmed(String client, String partner) {
        if (!partners.isActivePartner(partner)) throw new IllegalStateException("Partner not active");
        var kc = keycloak.findExact(client).orElseThrow(() -> new IllegalStateException("Keycloak not found"));
        var link = identities.findAdministrative(client).orElseThrow(() -> new IllegalStateException("Association not found"));
        if (!kc.enabled() || !link.enabled() || !partner.equals(link.partnerIdentifier())
                || identities.isEmergencyRevoked(client) || !projectionCompliant(client, true,
                        entitlements == null ? Set.of() : M2mLifecycleGuard.confirmedScopes(entitlements, client, partner)))
            throw new IllegalStateException("Activation not confirmed");
        return new PartnerM2mActivationView(client, partner, true, true);
    }

    private static String required(String s, int max) {
        if (s == null || s.isBlank() || s.strip().length() > max
                || s.chars().anyMatch(Character::isISOControl)) throw new IllegalArgumentException("Invalid request");
        return s.strip();
    }
}
