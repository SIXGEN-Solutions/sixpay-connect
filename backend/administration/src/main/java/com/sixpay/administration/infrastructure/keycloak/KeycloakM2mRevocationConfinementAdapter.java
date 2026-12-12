package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort;
import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort.Check;
import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort.Corroboration;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Separate strict read path; legacy lookup, provisioning and activation semantics are unchanged. */
final class KeycloakM2mRevocationConfinementAdapter implements KeycloakM2mRevocationConfinementPort {
    private static final String MARKER = "sixpay.prov2.managed";
    // Conservative same-execution freshness bound, not a D12 claim expiry or retry policy.
    private static final Duration MAX_PROOF_WINDOW = Duration.ofMinutes(1);
    private final KeycloakM2mAdminSettings settings;
    private final StrictKeycloakReadClient reads;
    private final IndependentKeycloakVisibilityPort independent;

    KeycloakM2mRevocationConfinementAdapter(KeycloakM2mAdminSettings settings, RestClient http,
                                           IndependentKeycloakVisibilityPort independent) {
        this.settings = Objects.requireNonNull(settings);
        this.reads = new StrictKeycloakReadClient(settings, http,
                () -> failure(Failure.PROVIDER_UNAVAILABLE),
                () -> failure(Failure.PROVIDER_UNAUTHORIZED));
        this.independent = Objects.requireNonNull(independent);
    }

    @Override public Proof prove(Target target) {
        validateTarget(target);
        Instant start = Instant.now();
        long monotonicStart = System.nanoTime();
        Check check = new Check(target, settings.baseUri(), settings.realm(), settings.adminClientId(),
                UUID.randomUUID(), start);
        // Do not send a provider observation to the independent verifier: no echo proof.
        Corroboration corroboration;
        try {
            corroboration = independent.verify(check).orElseThrow(
                    () -> failure(Failure.INDEPENDENT_EVIDENCE_UNAVAILABLE));
        } catch (RuntimeException ex) {
            // Never leak independent provider payloads or credentials through causes/messages.
            throw failure(Failure.INDEPENDENT_EVIDENCE_UNAVAILABLE);
        }
        validateCorroboration(check, corroboration, monotonicStart);
        try {
            String token = reads.token();
            // A fresh same-account self lookup is only an additional consistency check,
            // never a substitute for independent realm/population visibility.
            var admin = reads.exact(settings.adminClientId(), token);
            if (admin.size() != 1 || !(admin.getFirst() instanceof Map<?, ?> self)
                    || !settings.adminClientId().equals(self.get("clientId"))
                    || !Boolean.TRUE.equals(self.get("enabled"))) {
                throw failure(Failure.CONTRADICTORY_EVIDENCE);
            }
            UUID adminUuid = uuid(self.get("id"));
            var result = reads.exact(target.clientId(), token);
            Confinement confinement;
            UUID providerId = null;
            if (result.isEmpty()) {
                if (corroboration.confinement() != Confinement.ABSENT) {
                    throw failure(Failure.CONTRADICTORY_EVIDENCE);
                }
                confinement = Confinement.ABSENT;
            } else {
                if (result.size() != 1 || !(result.getFirst() instanceof Map<?, ?> client)) {
                    throw failure(Failure.CONTRADICTORY_EVIDENCE);
                }
                providerId = disabledIdentity(target.clientId(), client);
                if (providerId.equals(adminUuid) || corroboration.confinement() != Confinement.DISABLED
                        || !providerId.equals(corroboration.providerClientId())
                        || !providerId.equals(corroboration.historicalProviderClientId())) {
                    throw failure(Failure.CONTRADICTORY_EVIDENCE);
                }
                Object direct = reads.read(reads.clientsPath() + "/" + providerId, token);
                if (!(direct instanceof Map<?, ?> details)
                        || !providerId.equals(disabledIdentity(target.clientId(), details))) {
                    throw failure(Failure.CONTRADICTORY_EVIDENCE);
                }
                confinement = Confinement.DISABLED;
            }
            validateCorroboration(check, corroboration, monotonicStart);
            return new Proof(target, settings.realm(), Instant.now(), corroboration.evidenceReference(),
                    confinement, providerId);
        } catch (ProofException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            throw failure(switch (ex.getStatusCode().value()) {
                case 401 -> Failure.PROVIDER_UNAUTHORIZED;
                case 403 -> Failure.PROVIDER_FORBIDDEN;
                default -> Failure.PROVIDER_UNAVAILABLE;
            });
        } catch (RuntimeException ex) {
            // Includes malformed JSON, timeouts and unconfirmed HTTP responses. No retry.
            throw failure(Failure.PROVIDER_UNAVAILABLE);
        }
    }

    private void validateTarget(Target target) {
        if (target == null || !validClient(target.clientId()) || !validClient(settings.adminClientId())
                || target.clientId().equals(settings.adminClientId())
                || !validText(target.partnerIdentifier(), 64) || !validText(target.correlationId(), 150)
                || target.operationId() == null || target.claimVersion() < 1
                || target.claimVersion() == Long.MAX_VALUE) {
            throw failure(Failure.INVALID_TARGET);
        }
    }

    private static boolean validClient(String value) {
        return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
    }

    private static boolean validText(String value, int max) {
        return value != null && !value.isBlank() && value.length() <= max && value.equals(value.strip())
                && value.chars().noneMatch(Character::isISOControl);
    }

    private static void validateCorroboration(Check check, Corroboration proof, long monotonicStart) {
        if (proof == null || !check.equals(proof.check()) || proof.evidenceReference() == null
                || proof.observedAt() == null || proof.observedAt().isBefore(check.requestedAt())
                || proof.observedAt().isAfter(Instant.now())
                || System.nanoTime() - monotonicStart > MAX_PROOF_WINDOW.toNanos()
                || proof.confinement() == null) {
            throw failure(Failure.INDEPENDENT_EVIDENCE_UNAVAILABLE);
        }
        if ((proof.confinement() == Confinement.ABSENT && proof.providerClientId() != null)
                || (proof.confinement() == Confinement.DISABLED
                    && (proof.providerClientId() == null || !proof.providerClientId().equals(proof.historicalProviderClientId())))) {
            throw failure(Failure.CONTRADICTORY_EVIDENCE);
        }
    }

    private static UUID disabledIdentity(String expected, Map<?, ?> client) {
        if (!expected.equals(client.get("clientId")) || !Boolean.FALSE.equals(client.get("enabled"))
                || !(client.get("attributes") instanceof Map<?, ?> attrs) || !"true".equals(attrs.get(MARKER))) {
            throw failure(Failure.CONTRADICTORY_EVIDENCE);
        }
        return uuid(client.get("id"));
    }

    private static UUID uuid(Object value) {
        if (!(value instanceof String str)
                || !str.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) {
            throw failure(Failure.CONTRADICTORY_EVIDENCE);
        }
        return UUID.fromString(str);
    }

    private static ProofException failure(Failure failure) { return new ProofException(failure); }
}
