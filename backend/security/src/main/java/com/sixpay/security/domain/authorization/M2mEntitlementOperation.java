package com.sixpay.security.domain.authorization;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import com.sixpay.security.domain.authorization.M2mEntitlementPolicy.ProjectionStatus;

/** Durable request evidence. The canonical request is exact and is never logged. */
public record M2mEntitlementOperation(UUID machineIdentityId, String correlationId,
        long expectedVersion, long targetVersion, String partnerIdentifier, String actorSubject,
        String reason, String canonicalRequest, ProjectionStatus projectionStatus,
        Instant createdAt, Instant updatedAt) {

    public static String canonical(String partner, long expectedVersion, String reason, Set<String> scopes) {
        // All textual inputs are validated to exclude control characters before construction.
        return partner + "\n" + expectedVersion + "\n" + reason + "\n" + M2mEntitlementScope.canonical(scopes);
    }

    public Set<String> requestedScopes() {
        String[] fields = canonicalRequest.split("\n", -1);
        if (fields.length != 4 || !partnerIdentifier.equals(fields[0])
                || !Long.toString(expectedVersion).equals(fields[1]) || !reason.equals(fields[2]))
            throw new IllegalStateException("Invalid persisted entitlement request");
        return M2mEntitlementScope.validate(fields[3].isEmpty() ? List.of() : List.of(fields[3].split(",", -1)));
    }

    public M2mEntitlementPolicy confirmedResult() {
        if (projectionStatus != ProjectionStatus.CONFIRMED)
            throw new IllegalStateException("Operation not confirmed");
        var scopes = requestedScopes();
        return new M2mEntitlementPolicy(targetVersion, scopes, scopes, ProjectionStatus.CONFIRMED);
    }

    @Override public String toString() { return "M2mEntitlementOperation[RESTRICTED]"; }
}
