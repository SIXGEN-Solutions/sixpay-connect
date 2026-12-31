package com.sixpay.administration.application.port.output;

import java.util.Set;

/** Explicit optional-scope projection. Not exposed until runtime coordination is approved. */
public interface KeycloakM2mEntitlementProjectionPort {
    enum Failure { UNKNOWN, DRIFT }
    final class ProjectionException extends RuntimeException {
        private final Failure failure;
        public ProjectionException(Failure failure) {
            super("M2M entitlement projection failed: " + failure);
            this.failure = failure;
        }
        public Failure failure() { return failure; }
    }
    Set<String> replace(String clientId, Set<String> expected, Set<String> desired);
}
