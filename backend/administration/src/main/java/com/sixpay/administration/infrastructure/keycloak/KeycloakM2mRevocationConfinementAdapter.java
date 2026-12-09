package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort;
import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort.Check;
import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort.Corroboration;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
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
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final KeycloakM2mAdminSettings settings;
    private final RestClient http;
    private final IndependentKeycloakVisibilityPort independent;

    KeycloakM2mRevocationConfinementAdapter(KeycloakM2mAdminSettings settings, RestClient http,
                                           IndependentKeycloakVisibilityPort independent) {
        this.settings = Objects.requireNonNull(settings);
        this.http = Objects.requireNonNull(http);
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
            String token = accessToken();
            // A fresh same-account self lookup is only an additional consistency check,
            // never a substitute for independent realm/population visibility.
            var admin = exact(settings.adminClientId(), token);
            if (admin.size() != 1 || !(admin.getFirst() instanceof Map<?, ?> self)
                    || !settings.adminClientId().equals(self.get("clientId"))
                    || !Boolean.TRUE.equals(self.get("enabled"))) {
                throw failure(Failure.CONTRADICTORY_EVIDENCE);
            }
            UUID adminUuid = uuid(self.get("id"));
            var result = exact(target.clientId(), token);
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
                Object direct = read(clientsPath() + "/" + providerId, token);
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

    private String accessToken() {
        Object body = parse(http.post().uri("/realms/" + settings.realm() + "/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).accept(MediaType.APPLICATION_JSON)
                .body("grant_type=client_credentials&client_id=" + enc(settings.adminClientId())
                        + "&client_secret=" + enc(settings.adminClientSecret()))
                .retrieve().toEntity(String.class));
        if (!(body instanceof Map<?, ?> value) || !(value.get("access_token") instanceof String token)
                || token.isBlank() || token.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
            throw failure(Failure.PROVIDER_UNAUTHORIZED);
        }
        return token;
    }

    private List<?> exact(String id, String token) {
        Object body = parse(http.get().uri(u -> u.path(clientsPath())
                .queryParam("clientId", id).queryParam("search", "false").build())
                .headers(h -> h.setBearerAuth(token)).accept(MediaType.APPLICATION_JSON)
                .retrieve().toEntity(String.class));
        if (!(body instanceof List<?> result)) throw failure(Failure.PROVIDER_UNAVAILABLE);
        return result;
    }

    private Object read(String path, String token) {
        return parse(http.get().uri(path).headers(h -> h.setBearerAuth(token))
                .accept(MediaType.APPLICATION_JSON).retrieve().toEntity(String.class));
    }

    private static Object parse(ResponseEntity<String> response) {
        MediaType type = response.getHeaders().getContentType();
        String body = response.getBody();
        if (response.getStatusCode().value() != 200 || type == null
                || !MediaType.APPLICATION_JSON.isCompatibleWith(type)
                || body == null || body.isBlank()) {
            throw failure(Failure.PROVIDER_UNAVAILABLE);
        }
        return JSON.readValue(body, Object.class);
    }

    private String clientsPath() { return "/admin/realms/" + settings.realm() + "/clients"; }
    private static String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
    private static ProofException failure(Failure failure) { return new ProofException(failure); }
}
