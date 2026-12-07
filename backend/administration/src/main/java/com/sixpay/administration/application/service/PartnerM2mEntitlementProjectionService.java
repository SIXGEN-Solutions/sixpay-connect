package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.output.KeycloakM2mEntitlementProjectionPort;
import com.sixpay.administration.application.port.output.KeycloakM2mEntitlementProjectionPort.ProjectionException;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase.PolicyView;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase.ReplaceCommand;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase.ProjectionFailure;
import java.util.List;
import java.util.Objects;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.security.authentication.CurrentUserProvider;
import com.sixpay.security.authorization.M2mEntitlementCatalog;
import com.sixpay.security.application.port.input.M2mEntitlementConflictException;

/** Unwired local implementation: D12, human session/CSRF and strict runtime guard
 * must be demonstrated before composition or invocation against a real provider. */
public final class PartnerM2mEntitlementProjectionService {
    private final M2mEntitlementManagementUseCase security;
    private final KeycloakM2mEntitlementProjectionPort provider;
    private M2mLifecycleGuard lifecycle;
    private CurrentUserProvider users;

    public PartnerM2mEntitlementProjectionService(M2mEntitlementManagementUseCase security,
            KeycloakM2mEntitlementProjectionPort provider) {
        this.security = Objects.requireNonNull(security);
        this.provider = Objects.requireNonNull(provider);
    }

    public PartnerM2mEntitlementProjectionService(M2mEntitlementManagementUseCase security,
            KeycloakM2mEntitlementProjectionPort provider, M2mLifecycleCoordinationService coordination,
            CurrentUserProvider users) {
        this(security, provider);
        this.lifecycle = new M2mLifecycleGuard(coordination);
        this.users = Objects.requireNonNull(users);
    }

    public PolicyView get(String clientId) { return security.get(clientId); }

    /** No ambient transaction: Security reserves and confirms in independent transactions. */
    public PolicyView replace(String clientId, ReplaceCommand command) {
        var before = security.get(clientId);
        Operation claim = null;
        if (lifecycle != null) {
            if (command == null) throw new IllegalArgumentException("Missing entitlement command");
            M2mEntitlementCatalog.validate(command.scopes());
            String partner = metadata(command.partnerIdentifier(), 64);
            String correlation = metadata(command.correlationId(), 150);
            metadata(command.reason(), 500);
            if (!before.partnerIdentifier().equals(partner)) throw new M2mEntitlementConflictException();
            if (command.expectedVersion() < 0 || command.expectedVersion() == Long.MAX_VALUE)
                throw new IllegalArgumentException("Invalid entitlement command");
            if (!lifecycle.hasCompleted(clientId, partner, correlation, Kind.ENTITLEMENTS)
                    && (before.version() != command.expectedVersion() || !"CONFIRMED".equals(before.projectionStatus())))
                throw new M2mEntitlementConflictException();
            claim = lifecycle.begin(clientId, partner, correlation, users.requireCurrentUser().subject(), Kind.ENTITLEMENTS, true);
        }
        try {
        if (claim != null && claim.state() == State.COMPLETED && before.version() <= command.expectedVersion())
            throw new ProjectionException(KeycloakM2mEntitlementProjectionPort.Failure.DRIFT);
        if (claim != null) {
            lifecycle.check(claim);
            before = security.get(clientId);
        }
        var reservation = security.reserve(clientId, command);
        var pending = reservation.policy();
        if (claim != null && claim.state() == State.COMPLETED && !reservation.replay())
            throw new ProjectionException(KeycloakM2mEntitlementProjectionPort.Failure.DRIFT);
        if (reservation.replay()) {
            if ("CONFIRMED".equals(pending.projectionStatus())) {
                if (claim != null) lifecycle.complete(claim);
                return pending;
            }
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
            if (claim != null) lifecycle.check(claim);
            var verified = provider.replace(clientId, before.effectiveScopes(), pending.desiredScopes());
            if (!pending.desiredScopes().equals(verified))
                throw new ProjectionException(KeycloakM2mEntitlementProjectionPort.Failure.DRIFT);
            if (claim != null) lifecycle.check(claim);
            var result = security.confirm(clientId, command.partnerIdentifier(), command.correlationId(),
                    pending.version(), List.copyOf(verified));
            if (claim != null) lifecycle.complete(claim);
            return result;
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
        } catch (RuntimeException ex) {
            if (claim != null) lifecycle.unresolved(claim);
            throw ex;
        }
    }

    private static String metadata(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max || !value.equals(value.strip())
                || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid entitlement metadata");
        return value;
    }
}
