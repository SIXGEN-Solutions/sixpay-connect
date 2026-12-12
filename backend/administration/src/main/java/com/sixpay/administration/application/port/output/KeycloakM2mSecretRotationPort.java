package com.sixpay.administration.application.port.output;

/** Provider-specific secret rotation boundary. Values are transient and MUST NOT be logged. */
public interface KeycloakM2mSecretRotationPort {
    /** Mutating: exactly one Keycloak POST; outcome may be unknown on timeout. */
    SecretValue generate(String clientId);
    /** True only if Keycloak actually issues a client_credentials token. */
    boolean authenticates(String clientId, SecretValue secret);
    /** Mutating: delete previous/rotated credential, never retry automatically. */
    void invalidatePrevious(String clientId);
    default SecretValue generate(String clientId, java.util.Set<String> scopes) {
        if (scopes.isEmpty()) return generate(clientId);
        throw new IllegalStateException("Exact provider projection required");
    }
    default void invalidatePrevious(String clientId, java.util.Set<String> scopes) {
        if (!scopes.isEmpty()) throw new IllegalStateException("Exact provider projection required");
        invalidatePrevious(clientId);
    }

    final class SecretValue {
        private final String value;
        public SecretValue(String value) {
            if (value == null || value.isBlank()) throw new IllegalArgumentException("Empty secret");
            this.value = value;
        }
        public String value() { return value; }
        @Override public String toString() { return "SecretValue[REDACTED]"; }
    }
}
