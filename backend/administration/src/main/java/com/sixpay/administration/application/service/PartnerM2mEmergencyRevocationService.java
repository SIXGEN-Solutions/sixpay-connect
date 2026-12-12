package com.sixpay.administration.application.service;

import com.sixpay.administration.application.model.PartnerM2mEmergencyRevocationView;
import com.sixpay.administration.application.port.input.PartnerM2mEmergencyRevocationUseCase;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.administration.application.port.output.M2mEmergencyRevocationOperationPort;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.springframework.security.access.AccessDeniedException;

import java.util.Objects;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;

/** Emergency containment before remote disable. No provider replay after UNKNOWN. */
public final class PartnerM2mEmergencyRevocationService implements PartnerM2mEmergencyRevocationUseCase {
    private final KeycloakM2mClientAdministrationPort keycloak;
    private final PartnerMachineIdentityManagementUseCase identities;
    private final CurrentUserProvider users;
    private final M2mEmergencyRevocationOperationPort operations;
    private M2mLifecycleCoordinationService coordination;

    public PartnerM2mEmergencyRevocationService(KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase identities, CurrentUserProvider users,
            M2mEmergencyRevocationOperationPort operations) {
        this.keycloak = Objects.requireNonNull(keycloak);
        this.identities = Objects.requireNonNull(identities);
        this.users = Objects.requireNonNull(users);
        this.operations = Objects.requireNonNull(operations);
    }

    public PartnerM2mEmergencyRevocationService(KeycloakM2mClientAdministrationPort keycloak,
            PartnerMachineIdentityManagementUseCase identities, CurrentUserProvider users,
            M2mEmergencyRevocationOperationPort operations, M2mLifecycleCoordinationService coordination) {
        this(keycloak, identities, users, operations);
        this.coordination = Objects.requireNonNull(coordination);
    }

    @Override
    public PartnerM2mEmergencyRevocationView revoke(String rawClient, String rawPartner, String rawCorrelation) {
        var user = users.requireCurrentUser();
        if (!user.hasAuthority("ROLE_ADMIN")) throw new AccessDeniedException("ADMIN required");
        String actor = required(user.subject(), 150);
        String client = required(rawClient, 128);
        String partner = required(rawPartner, 64);
        String correlation = required(rawCorrelation, 150);
        if (!client.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))
            throw new IllegalArgumentException("Invalid M2M clientId");
        var link = identities.findAdministrative(client)
                .orElseThrow(() -> new M2mEmergencyRevocationConflictException());
        if (!partner.equals(link.partnerIdentifier())) throw new M2mEmergencyRevocationConflictException();
        Operation claim = null;
        if (coordination != null) {
            var reserved = coordination.reserve(client, partner, correlation, actor, Kind.REVOCATION)
                    .orElseThrow(M2mEmergencyRevocationConflictException::new);
            claim = coordination.transition(reserved.id(), reserved.version(), State.RESERVED, State.IN_FLIGHT);
        }
        try {
        // Provider ownership is verified by the existing Keycloak adapter before any provider mutation.
        // Do not claim success or retry if the operation has already been reserved.
        if (!operations.reserve(client, partner, correlation, actor))
            throw new M2mEmergencyRevocationConflictException();

        identities.emergencyRevoke(client, partner, correlation); // Durable Security row lock + audit.
        if (!identities.isEmergencyRevoked(client) || identities.findAdministrative(client)
                .map(current -> current.enabled() || !partner.equals(current.partnerIdentifier())).orElse(true))
            throw new IllegalStateException("Security containment unconfirmed");
        operations.transition(client, correlation, "STARTED", "SECURITY_CONFIRMED");
        operations.transition(client, correlation, "SECURITY_CONFIRMED", "REMOTE_IN_FLIGHT");
        // A remote timeout leaves REMOTE_IN_FLIGHT until human reconciliation; never auto-repeat.
        var remote = keycloak.disable(client);
        if (remote.enabled() || !client.equals(remote.clientId()))
            throw new IllegalStateException("Keycloak disable unconfirmed");
        var verified = keycloak.findExact(client)
                .orElseThrow(() -> new IllegalStateException("Keycloak client unavailable"));
        if (verified.enabled() || !client.equals(verified.clientId())
                || !identities.isEmergencyRevoked(client)
                || identities.findAdministrative(client).map(current -> current.enabled()).orElse(true))
            throw new IllegalStateException("Emergency revocation unconfirmed");
        if (claim != null) coordination.requireRevocationConvergence(claim);
        operations.transition(client, correlation, "REMOTE_IN_FLIGHT", "COMPLETED");
        if (claim != null) coordination.transition(claim.id(), claim.version(), State.IN_FLIGHT, State.COMPLETED);
        return new PartnerM2mEmergencyRevocationView(client, partner, false, false);
        } catch (RuntimeException failure) {
            if (claim != null) new M2mLifecycleGuard(coordination).unresolved(claim);
            throw failure;
        }
    }

    private static String required(String value, int max) {
        if (value == null || value.isBlank() || value.strip().length() > max
                || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid emergency revocation request");
        return value.strip();
    }
}
