package com.sixpay.administration.infrastructure.keycloak;

import java.net.URI;

/** Never expose this record in controller responses, logs or audit messages. */
public record KeycloakM2mAdminSettings(URI baseUri, String realm,
                                       String adminClientId, String adminClientSecret, String audience) {
    public KeycloakM2mAdminSettings(URI baseUri, String realm, String adminClientId, String adminClientSecret) {
        this(baseUri, realm, adminClientId, adminClientSecret, "sixpay-api");
    }
    public KeycloakM2mAdminSettings {
        if (baseUri == null || baseUri.getHost() == null || baseUri.getUserInfo() != null
                || baseUri.getQuery() != null || baseUri.getFragment() != null
                || !baseUri.getPath().matches("/?")
                || !("https".equalsIgnoreCase(baseUri.getScheme())
                  || ("http".equalsIgnoreCase(baseUri.getScheme())
                      && ("localhost".equals(baseUri.getHost()) || "127.0.0.1".equals(baseUri.getHost()))))) {
            throw new KeycloakM2mAdminException(KeycloakM2mAdminException.Category.INVALID_CONFIGURATION);
        }
        if (audience == null || audience.isBlank() || !audience.equals(audience.strip())
                || audience.chars().anyMatch(Character::isISOControl) || realm == null || !realm.matches("[a-zA-Z0-9_-]{1,80}")
                || adminClientId == null || adminClientId.isBlank()
                || adminClientSecret == null || adminClientSecret.isBlank()) {
            throw new KeycloakM2mAdminException(KeycloakM2mAdminException.Category.INVALID_CONFIGURATION);
        }
    }
    @Override public String toString() { return "KeycloakM2mAdminSettings[REDACTED]"; }
}
