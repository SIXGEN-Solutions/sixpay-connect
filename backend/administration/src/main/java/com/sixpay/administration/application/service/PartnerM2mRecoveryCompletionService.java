package com.sixpay.administration.application.service;

import com.sixpay.administration.application.model.PartnerM2mActivationView;
import com.sixpay.administration.application.port.input.PartnerM2mRecoveryCompletionUseCase;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.administration.application.port.output.M2mActivationOperationPort;
import com.sixpay.administration.application.port.output.PartnerProvisioningEligibilityPort;
import com.sixpay.security.application.port.input.PartnerM2mActivationAuditEvidenceQuery;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.springframework.security.access.AccessDeniedException;
import java.util.Objects;
import java.util.Set;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;

/**
 * Recovery only after operator-enforced quiescence of ALL previous SIXPAY workers.
 * Persistent CAS claim prevents overlapping recoverers; a failed claim remains
 * RECOVERY_IN_FLIGHT for manual investigation. No Keycloak/Security write.
 */
public final class PartnerM2mRecoveryCompletionService implements PartnerM2mRecoveryCompletionUseCase {
    private static final Set<String> RECOVERABLE =
            Set.of("UNKNOWN", "REMOTE_IN_FLIGHT", "SECURITY_IN_FLIGHT");
    private final KeycloakM2mClientAdministrationPort keycloak;
    private final PartnerMachineIdentityManagementUseCase identities;
    private final PartnerProvisioningEligibilityPort partners;
    private final CurrentUserProvider users;
    private final M2mActivationOperationPort operations;
    private final PartnerM2mActivationAuditEvidenceQuery audits;
    private M2mLifecycleCoordinationService coordination;
    private M2mEntitlementManagementUseCase entitlements;

    public PartnerM2mRecoveryCompletionService(KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase identities,
            PartnerProvisioningEligibilityPort partners, CurrentUserProvider users,
            M2mActivationOperationPort operations, PartnerM2mActivationAuditEvidenceQuery audits) {
        this.keycloak = Objects.requireNonNull(keycloak);
        this.identities = Objects.requireNonNull(identities);
        this.partners = Objects.requireNonNull(partners);
        this.users = Objects.requireNonNull(users);
        this.operations = Objects.requireNonNull(operations);
        this.audits = Objects.requireNonNull(audits);
    }

    public PartnerM2mRecoveryCompletionService(KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase identities,
            PartnerProvisioningEligibilityPort partners, CurrentUserProvider users,
            M2mActivationOperationPort operations, PartnerM2mActivationAuditEvidenceQuery audits,
            M2mLifecycleCoordinationService coordination, M2mEntitlementManagementUseCase entitlements) {
        this(keycloak, identities, partners, users, operations, audits);
        this.coordination = Objects.requireNonNull(coordination);
        this.entitlements = Objects.requireNonNull(entitlements);
    }

    @Override
    public PartnerM2mActivationView complete(String rawClient, String rawPartner,
            String rawCorrelation, String expectedStatus, boolean priorWorkersStopped) {
        var actor = users.requireCurrentUser();
        if (!actor.hasAuthority("ROLE_ADMIN")) throw new AccessDeniedException("ADMIN required");
        if (!priorWorkersStopped) throw new IllegalStateException("Prior workers must be stopped and verified");
        String client = required(rawClient, 128);
        String partner = required(rawPartner, 64);
        String correlation = required(rawCorrelation, 150);
        if (!client.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))
            throw new IllegalArgumentException("Invalid clientId");
        if (!RECOVERABLE.contains(expectedStatus)) throw new IllegalArgumentException("Unrecoverable status");

        var op = operations.load(client);
        if (!client.equals(op.clientId()) || !partner.equals(op.partnerIdentifier())
                || !correlation.equals(op.correlationId()) || !expectedStatus.equals(op.status()))
            throw new IllegalStateException("Recovery operation mismatch");
        if (!partners.isActivePartner(partner)) throw new IllegalStateException("Partner inactive");

        if (coordination != null && identities.isEmergencyRevoked(client))
            throw new IllegalStateException("Emergency-revoked identity");
        Operation claim = coordination == null ? null : coordination.claimActivationRecovery(
                client, partner, correlation, required(actor.subject(), 150), priorWorkersStopped);
        // Durable exclusive claim BEFORE reading resources. A failed verification
        // intentionally leaves the claim; retry requires separate manual incident review.
        if (!operations.claimRecovery(client, partner, correlation, expectedStatus, required(actor.subject(), 150)))
            throw new IllegalStateException("Concurrent recovery or stale operation");

        var kc = keycloak.findExact(client)
                .orElseThrow(() -> new IllegalStateException("Keycloak client missing"));
        if (!client.equals(kc.clientId()) || !kc.enabled()
                || !(entitlements == null
                    ? keycloak.isOwnedEnabledAndScopeRestricted(client) && keycloak.isAudienceCompliant(client)
                    : keycloak.isProjectionCompliant(client, true,
                        M2mLifecycleGuard.confirmedScopes(entitlements, client, partner)))
                || identities.isEmergencyRevoked(client))
            throw new IllegalStateException("Keycloak activation or ownership not confirmed");
        var link = identities.findAdministrative(client)
                .orElseThrow(() -> new IllegalStateException("Security association missing"));
        if (!client.equals(link.machineSubject()) || !partner.equals(link.partnerIdentifier()) || !link.enabled())
            throw new IllegalStateException("Security activation not confirmed");
        if (!audits.hasCommittedEnable(client, partner, correlation, op.actor()))
            throw new IllegalStateException("Security audit unverified or superseded");
        if (!partners.isActivePartner(partner)) throw new IllegalStateException("Partner became inactive");

        if (claim != null) coordination.requireCurrent(claim);
        if (identities.isEmergencyRevoked(client)) throw new IllegalStateException("Emergency-revoked identity");
        operations.transition(client, correlation, "RECOVERY_IN_FLIGHT", "COMPLETED");
        if (claim != null) coordination.transition(claim.id(), claim.version(), State.RECOVERY_IN_FLIGHT, State.COMPLETED);
        return new PartnerM2mActivationView(client, partner, true, true);
    }

    private static String required(String value, int length) {
        if (value == null || value.isBlank() || value.strip().length() > length
                || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid recovery request");
        return value.strip();
    }
}
