package com.sixpay.administration.application.port.output;

import com.sixpay.administration.application.port.output.KeycloakM2mSecretRotationPort.SecretValue;

/** Vault-neutral port: concrete adapters require explicit approval and feature activation. */
public interface M2mRotationVaultPort {
    /** Must fail closed when the vault is unavailable; not a cached readiness value. */
    void requireReady(String clientId, String partnerIdentifier);
    SecretValue current(String clientId, String partnerIdentifier);
    /** Durable and access-controlled pending version; no secret is returned by HTTP API. */
    void stage(String clientId, String partnerIdentifier, SecretValue secret, String correlationId);
    /** External, authenticated proof that the partner adopted the staged credential. */
    void requireAdopted(String clientId, String partnerIdentifier, String correlationId);
    SecretValue pending(String clientId, String partnerIdentifier, String correlationId);
    /** Atomically make pending version primary after provider invalidation is verified. */
    void promote(String clientId, String partnerIdentifier, String correlationId);
}
