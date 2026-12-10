package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.Confinement;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Read-only foundation. Deliberately not registered as a runtime bean.
 * A qualified trust source must establish realm/instance identity, population visibility,
 * least privilege, historical ownership and continuous exclusion. No operator input fallback.
 */
final class IndependentKeycloakCorroborationAdapter implements IndependentKeycloakVisibilityPort {
    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final KeycloakM2mAdminSettings verifier;
    private final String runtimeClientId;
    private final RestClient http;
    private final TrustSource trust;
    private final EvidenceRetention retention;

    /** Internal dependency, not a request DTO. Implementations need separate qualification. */
    interface TrustSource {
        Optional<Qualification> qualify(Check check, String verifierClientId);
        boolean stillValid(Check check, Qualification qualification);
    }

    /** References must resolve to real evidence, not caller assertions or random UUIDs. */
    record Qualification(Check check, String verifierClientId, UUID visibilityReference,
                         UUID exclusionReference, UUID historicalProviderClientId) {}

    /** Retain the complete non-secret observation and provenance before returning its reference. */
    interface EvidenceRetention {
        Optional<UUID> retain(Observation observation);
    }

    record Observation(Check check, Qualification qualification, Instant observedAt,
                       Confinement confinement, UUID providerClientId) {}

    IndependentKeycloakCorroborationAdapter(KeycloakM2mAdminSettings verifier, String runtimeClientId,
                                           TrustSource trust, EvidenceRetention retention) {
        this.verifier = Objects.requireNonNull(verifier);
        if (!validId(runtimeClientId) || !validId(verifier.adminClientId())
                || runtimeClientId.equals(verifier.adminClientId())
                || !"http".equalsIgnoreCase(verifier.baseUri().getScheme())
                || !"127.0.0.1".equals(verifier.baseUri().getHost())
                    && !"localhost".equals(verifier.baseUri().getHost())) {
            throw new IllegalArgumentException("Invalid local independent verifier configuration");
        }
        this.runtimeClientId = runtimeClientId;
        this.trust = Objects.requireNonNull(trust);
        this.retention = Objects.requireNonNull(retention);
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER)
                .proxy(new ProxySelector() {
                    @Override public List<Proxy> select(URI uri) { return List.of(Proxy.NO_PROXY); }
                    @Override public void connectFailed(URI uri, SocketAddress address, IOException ex) { }
                }).build());
        factory.setReadTimeout(Duration.ofSeconds(7));
        this.http = RestClient.builder().baseUrl(verifier.baseUri().toString()).requestFactory(factory).build();
    }

    @Override public Optional<Corroboration> verify(Check check) {
        long started = System.nanoTime();
        try {
            if (!valid(check) || !fresh(check, started)) return Optional.empty();
            var q = trust.qualify(check, verifier.adminClientId()).orElseThrow();
            if (!check.equals(q.check()) || !verifier.adminClientId().equals(q.verifierClientId())
                    || q.visibilityReference() == null || q.exclusionReference() == null
                    || !trust.stillValid(check, q) || !fresh(check, started)) return Optional.empty();
            String token = token();
            Map<?, ?> self = single(exact(verifier.adminClientId(), token));
            Map<?, ?> admin = single(exact(runtimeClientId, token));
            UUID selfId = identity(self, verifier.adminClientId());
            UUID adminId = identity(admin, runtimeClientId);
            if (selfId.equals(adminId) || !Boolean.TRUE.equals(self.get("enabled"))
                    || !Boolean.TRUE.equals(admin.get("enabled"))) return Optional.empty();
            var matches = exact(check.target().clientId(), token);
            Confinement state;
            UUID current = null;
            if (matches.isEmpty()) {
                state = Confinement.ABSENT;
            } else {
                current = disabled(single(matches), check.target().clientId());
                if (current.equals(selfId) || current.equals(adminId)
                        || !current.equals(q.historicalProviderClientId())) return Optional.empty();
                Object direct = read(clientsPath() + "/" + current, token);
                if (!(direct instanceof Map<?, ?> details)
                        || !current.equals(disabled(details, check.target().clientId()))) return Optional.empty();
                state = Confinement.DISABLED;
            }
            if (!fresh(check, started) || !trust.stillValid(check, q)) return Optional.empty();
            Instant observed = Instant.now();
            var observation = new Observation(check, q, observed, state, current);
            var reference = retention.retain(observation).orElseThrow();
            if (!fresh(check, started) || !trust.stillValid(check, q)) return Optional.empty();
            return Optional.of(new Corroboration(check, reference, observed, state, current,
                    q.historicalProviderClientId()));
        } catch (RuntimeException ex) {
            // Do not propagate provider bodies, secret values or exception causes.
            return Optional.empty();
        }
    }

    private boolean valid(Check c) {
        if (c == null || c.target() == null || !verifier.baseUri().equals(c.providerOrigin())
                || !verifier.realm().equals(c.realm()) || !runtimeClientId.equals(c.adminClientId())
                || c.executionId() == null || c.requestedAt() == null) return false;
        var t = c.target();
        return validId(t.clientId()) && !runtimeClientId.equals(t.clientId())
                && !verifier.adminClientId().equals(t.clientId()) && validText(t.partnerIdentifier(), 64)
                && validText(t.correlationId(), 150) && t.operationId() != null
                && t.claimVersion() > 0 && t.claimVersion() < Long.MAX_VALUE;
    }

    private static boolean validId(String s) { return s != null && s.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"); }
    private static boolean validText(String s, int max) {
        return s != null && !s.isBlank() && s.length() <= max && s.equals(s.strip())
                && s.chars().noneMatch(Character::isISOControl);
    }
    private static boolean fresh(Check c, long started) {
        Instant now = Instant.now();
        return !c.requestedAt().isAfter(now) && Duration.between(c.requestedAt(), now).compareTo(WINDOW) <= 0
                && System.nanoTime() - started <= WINDOW.toNanos();
    }
    private String token() {
        Object body = parse(http.post().uri("/realms/" + verifier.realm() + "/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).accept(MediaType.APPLICATION_JSON)
                .body("grant_type=client_credentials&client_id=" + enc(verifier.adminClientId())
                        + "&client_secret=" + enc(verifier.adminClientSecret())).retrieve().toEntity(String.class));
        if (!(body instanceof Map<?, ?> m) || !(m.get("access_token") instanceof String token)
                || token.isBlank() || token.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
            throw invalid();
        }
        return token;
    }
    private List<?> exact(String id, String token) {
        Object body = parse(http.get().uri(u -> u.path(clientsPath()).queryParam("clientId", id)
                .queryParam("search", "false").build()).headers(h -> h.setBearerAuth(token))
                .accept(MediaType.APPLICATION_JSON).retrieve().toEntity(String.class));
        if (!(body instanceof List<?> list)) throw invalid();
        return list;
    }
    private Object read(String path, String token) {
        return parse(http.get().uri(path).headers(h -> h.setBearerAuth(token))
                .accept(MediaType.APPLICATION_JSON).retrieve().toEntity(String.class));
    }
    private static Object parse(ResponseEntity<String> response) {
        MediaType type = response.getHeaders().getContentType();
        String body = response.getBody();
        if (response.getStatusCode().value() != 200 || type == null
                || !MediaType.APPLICATION_JSON.isCompatibleWith(type) || body == null || body.isBlank()) throw invalid();
        return JSON.readValue(body, Object.class);
    }
    private static Map<?, ?> single(List<?> list) {
        if (list.size() != 1 || !(list.getFirst() instanceof Map<?, ?> m)) throw invalid();
        return m;
    }
    private static UUID identity(Map<?, ?> m, String expected) {
        if (!expected.equals(m.get("clientId")) || !(m.get("id") instanceof String id)
                || !id.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")) throw invalid();
        return UUID.fromString(id);
    }
    private static UUID disabled(Map<?, ?> m, String expected) {
        if (!Boolean.FALSE.equals(m.get("enabled")) || !(m.get("attributes") instanceof Map<?, ?> attrs)
                || !"true".equals(attrs.get("sixpay.prov2.managed"))) throw invalid();
        return identity(m, expected);
    }
    private String clientsPath() { return "/admin/realms/" + verifier.realm() + "/clients"; }
    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
    private static IllegalStateException invalid() { return new IllegalStateException("Invalid independent IAM observation"); }
}
