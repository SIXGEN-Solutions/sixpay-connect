package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.output.KeycloakM2mEntitlementProjectionPort;
import com.sixpay.administration.application.port.output.KeycloakM2mEntitlementProjectionPort.ProjectionException;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase.PolicyView;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase.ReplaceCommand;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase.ProjectionFailure;
import java.util.List;
import java.util.Objects;

/** Unwired local implementation: D12, human session/CSRF and strict runtime guard
 * must be demonstrated before composition or invocation against a real provider. */
public final class PartnerM2mEntitlementProjectionService {
    private final M2mEntitlementManagementUseCase security;
    private final KeycloakM2mEntitlementProjectionPort provider;

    public PartnerM2mEntitlementProjectionService(M2mEntitlementManagementUseCase security,
            KeycloakM2mEntitlementProjectionPort provider) {
        this.security = Objects.requireNonNull(security);
        this.provider = Objects.requireNonNull(provider);
    }

    public PolicyView get(String clientId) { return security.get(clientId); }

    /** No ambient transaction: Security reserves and confirms in independent transactions. */
    public PolicyView replace(String clientId, ReplaceCommand command) {
        var before = security.get(clientId);
        var reservation = security.reserve(clientId, command);
        var pending = reservation.policy();
        if (reservation.replay()) {
            if ("CONFIRMED".equals(pending.projectionStatus())) return pending;
            throw new ProjectionException(KeycloakM2mEntitlementProjectionPort.Failure.UNKNOWN);
        }
        try {
            if (before.version() != command.expectedVersion()
                    || !"CONFIRMED".equals(before.projectionStatus())
                    || !"PENDING".equals(pending.projectionStatus())
                    || pending.version() != before.version() + 1
                    || !clientId.equals(pending.clientId())
                    || !command.partnerIdentifier().equals(pending.partnerIdentifier())) {
                throw new ProjectionException(KeycloakM2mEntitlementProjectionPort.Failure.DRIFT);
            }
            var verified = provider.replace(clientId, before.effectiveScopes(), pending.desiredScopes());
            if (!pending.desiredScopes().equals(verified))
                throw new ProjectionException(KeycloakM2mEntitlementProjectionPort.Failure.DRIFT);
            return security.confirm(clientId, command.partnerIdentifier(), command.correlationId(),
                    pending.version(), List.copyOf(verified));
        } catch (RuntimeException ex) {
            var failure = ex instanceof ProjectionException p && p.failure() == KeycloakM2mEntitlementProjectionPort.Failure.DRIFT
                    ? ProjectionFailure.DRIFT : ProjectionFailure.UNKNOWN;
            try {
                security.markUnconfirmed(clientId, command.partnerIdentifier(), command.correlationId(),
                        pending.version(), failure);
            } catch (RuntimeException ignored) {
                // PENDING is already durable; never retry a mutation or claim success.
            }
            throw new ProjectionException(KeycloakM2mEntitlementProjectionPort.Failure.valueOf(failure.name()));
        }
    }
}
