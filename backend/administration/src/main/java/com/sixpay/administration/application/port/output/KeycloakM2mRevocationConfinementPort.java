package com.sixpay.administration.application.port.output;

import java.time.Instant;
import java.util.UUID;

/** Local-only read proof. No identity or Keycloak client mutation, no journal finalization. */
public interface KeycloakM2mRevocationConfinementPort {
    enum Confinement { ABSENT, DISABLED }

    /** Administration supplies these values from the durable D12 claim and historical journals. */
    record Target(String clientId, String partnerIdentifier, String correlationId,
                  UUID operationId, long claimVersion) {}

    /** No raw provider representations, token, secret or independent operator credentials. */
    record Proof(Target target, String realm, Instant proofTime, UUID visibilityEvidenceReference,
                 Confinement confinement, UUID providerClientId) {}

    enum Failure { INVALID_TARGET, INDEPENDENT_EVIDENCE_UNAVAILABLE, CONTRADICTORY_EVIDENCE,
                   PROVIDER_UNAUTHORIZED, PROVIDER_FORBIDDEN, PROVIDER_UNAVAILABLE }

    final class ProofException extends RuntimeException {
        private final Failure failure;
        public ProofException(Failure failure) {
            super("Keycloak revocation proof failed: " + failure);
            this.failure = failure;
        }
        public Failure failure() { return failure; }
    }

    Proof prove(Target target);
}
