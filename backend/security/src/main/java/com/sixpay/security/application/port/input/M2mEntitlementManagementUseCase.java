package com.sixpay.security.application.port.input;

import java.util.List;
import java.util.Set;

/** In-process Security surface. No HTTP endpoint or provider access in C.2.
 * Future Administration must prove human session/CSRF, managed provider ownership,
 * exact projection and durable cross-operation coordination before invoking mutations.
 */
public interface M2mEntitlementManagementUseCase {
    record ReplaceCommand(String partnerIdentifier, List<String> scopes, long expectedVersion,
                          String correlationId, String reason) {
        @Override public String toString() { return "ReplaceCommand[RESTRICTED]"; }
    }
    record PolicyView(String clientId, String partnerIdentifier, Set<String> desiredScopes,
                      Set<String> effectiveScopes, long version, String projectionStatus) {
        public PolicyView {
            desiredScopes = Set.copyOf(desiredScopes);
            effectiveScopes = Set.copyOf(effectiveScopes);
        }
    }
    /** replay=true forbids provider mutation; non-confirmed replay maps to HTTP 503 in C.3. */
    record Reservation(PolicyView policy, boolean replay) { }
    enum ProjectionFailure { UNKNOWN, DRIFT }

    PolicyView get(String clientId);
    Reservation reserve(String clientId, ReplaceCommand command);
    PolicyView confirm(String clientId, String partnerIdentifier, String correlationId,
                       long targetVersion, List<String> verifiedScopes);
    PolicyView markUnconfirmed(String clientId, String partnerIdentifier, String correlationId,
                               long targetVersion, ProjectionFailure failure);
}
