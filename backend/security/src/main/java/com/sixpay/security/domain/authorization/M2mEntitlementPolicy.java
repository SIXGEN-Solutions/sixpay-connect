package com.sixpay.security.domain.authorization;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/** Security-owned immutable policy. A non-confirmed policy authorizes nothing. */
public record M2mEntitlementPolicy(long version, Set<String> desiredScopes,
        Set<String> effectiveScopes, ProjectionStatus projectionStatus) {
    public enum ProjectionStatus { CONFIRMED, PENDING, UNKNOWN, DRIFT }

    public M2mEntitlementPolicy {
        if (version < 0) throw new IllegalArgumentException("Invalid policy version");
        desiredScopes = M2mEntitlementScope.validate(desiredScopes);
        effectiveScopes = M2mEntitlementScope.validate(effectiveScopes);
        Objects.requireNonNull(projectionStatus);
        if (!desiredScopes.containsAll(effectiveScopes)
                || (projectionStatus == ProjectionStatus.CONFIRMED && !desiredScopes.equals(effectiveScopes)))
            throw new IllegalArgumentException("Inconsistent M2M entitlement policy");
        if (version == 0 && (projectionStatus != ProjectionStatus.CONFIRMED || !desiredScopes.isEmpty()))
            throw new IllegalArgumentException("Invalid initial policy");
    }

    public static M2mEntitlementPolicy initial() {
        return new M2mEntitlementPolicy(0, Set.of(), Set.of(), ProjectionStatus.CONFIRMED);
    }

    public M2mEntitlementPolicy reserve(Set<String> requested) {
        if (projectionStatus != ProjectionStatus.CONFIRMED || version == Long.MAX_VALUE)
            throw new IllegalStateException("Policy is not replaceable");
        var desired = M2mEntitlementScope.validate(requested);
        var retained = new HashSet<>(effectiveScopes);
        retained.retainAll(desired);
        return new M2mEntitlementPolicy(version + 1, desired, retained, ProjectionStatus.PENDING);
    }

    public M2mEntitlementPolicy confirm(Set<String> verifiedScopes) {
        if (projectionStatus != ProjectionStatus.PENDING || !desiredScopes.equals(verifiedScopes))
            throw new IllegalStateException("Projection is not exactly confirmed");
        return new M2mEntitlementPolicy(version, desiredScopes, desiredScopes, ProjectionStatus.CONFIRMED);
    }

    public M2mEntitlementPolicy uncertain(ProjectionStatus status) {
        if (projectionStatus != ProjectionStatus.PENDING
                || (status != ProjectionStatus.UNKNOWN && status != ProjectionStatus.DRIFT))
            throw new IllegalStateException("Invalid unconfirmed transition");
        return new M2mEntitlementPolicy(version, desiredScopes, effectiveScopes, status);
    }

    public boolean allows(String scope) {
        return projectionStatus == ProjectionStatus.CONFIRMED && effectiveScopes.contains(scope);
    }
}
