package com.sixpay.administration.application.port.output;

import java.net.URI;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.Target;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.Confinement;

/** Trusted in-process boundary, never an HTTP DTO or a caller-supplied attestation.
 * Implementations must independently establish the current realm identity, actual effective
 * visibility of the target population for the configured runtime account, target state,
 * and exclusion of concurrent external IAM changes, using authorized independent evidence.
 * An old HF1 report, successful self-lookup, role names alone, UUID alone, or an operator
 * assertion is not sufficient. Return empty if any fact cannot be established. No new
 * privilege, credential configuration, or provider endpoint is authorized by this port.
 */
public interface IndependentKeycloakVisibilityPort {
    record Check(Target target, URI providerOrigin, String realm, String adminClientId,
                 UUID executionId, Instant requestedAt) {}

    /** The reference must resolve to retained, independently verified, non-secret evidence.
     * For DISABLED, historicalProviderClientId must be independently established from
     * historical ownership evidence, not inferred from the current provider response.
     * ABSENT has no current providerClientId; historical identity may be unavailable.
     */
    record Corroboration(Check check, UUID evidenceReference, Instant observedAt,
                         Confinement confinement, UUID providerClientId,
                         UUID historicalProviderClientId) {}

    Optional<Corroboration> verify(Check check);
}
