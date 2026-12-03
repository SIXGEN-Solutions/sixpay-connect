package com.sixpay.administration.infrastructure.keycloak;

/** Deliberately excludes provider payloads, tokens and credentials. */
public final class KeycloakM2mAdminException extends RuntimeException {
    public enum Category { INVALID_CONFIGURATION, UNAUTHORIZED, FORBIDDEN, CONFLICT, UNKNOWN_OUTCOME, PROVIDER_FAILURE }
    private final Category category;
    public KeycloakM2mAdminException(Category category) {
        super("Keycloak administration failed: " + category);
        this.category = category;
    }
    public Category category() { return category; }
}
