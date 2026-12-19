package com.sixpay.security.application.port.input;

/** Authoritative per-request check, after JWT validation and exact JWT scope match. */
@FunctionalInterface
public interface M2mEntitlementAuthorizationUseCase {
    boolean isAuthorized(String clientId, String requiredScope);
}
