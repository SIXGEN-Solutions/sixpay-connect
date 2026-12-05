package com.sixpay.administration.infrastructure.vault;

import com.sixpay.administration.application.port.output.KeycloakM2mSecretRotationPort.SecretValue;
import com.sixpay.administration.application.port.output.M2mRotationVaultPort;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;

/** PROV-4C.6: LOCAL-only Vault KV-v2/AppRole adapter. No delivery or HTTP credentials. */
public final class HashicorpVaultM2mRotationAdapter implements M2mRotationVaultPort {
    private final RestClient http;
    private final String mount;
    private final String prefix;
    private final String roleId;
    private final String secretId;

    public HashicorpVaultM2mRotationAdapter(URI address, String mount, String prefix,
            String roleId, String secretId) {
        Objects.requireNonNull(address, "Vault address required");
        String scheme = address.getScheme();
        String host = address.getHost();
        boolean loopback = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host)
                || "::1".equals(host) || "[::1]".equals(host);
        if (!("https".equalsIgnoreCase(scheme) || ("http".equalsIgnoreCase(scheme) && loopback))
                || host == null || address.getUserInfo() != null || address.getQuery() != null
                || address.getFragment() != null || !("".equals(address.getPath()) || "/".equals(address.getPath())))
            throw invalidConfiguration();
        this.mount = safePath(mount);
        this.prefix = safePath(prefix);
        this.roleId = secretSetting(roleId);
        this.secretId = secretSetting(secretId);
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(Duration.ofSeconds(7));
        this.http = RestClient.builder().baseUrl(address.toString()).requestFactory(factory).build();
    }

    @Override public void requireReady(String clientId, String partnerIdentifier) {
        readCredentials(clientId, partnerIdentifier); // Real authenticated read, not cached health.
    }

    @Override public SecretValue current(String clientId, String partnerIdentifier) {
        return new SecretValue(readCredentials(clientId, partnerIdentifier).currentSecret());
    }

    @Override public void stage(String clientId, String partnerIdentifier,
            SecretValue secret, String correlationId) {
        Objects.requireNonNull(secret, "Secret required");
        String correlation = requiredId(correlationId, 150);
        CredentialState existing = readCredentials(clientId, partnerIdentifier);
        if (!existing.pendingCorrelation().isEmpty() || secret.value().equals(existing.currentSecret()))
            throw conflict();
        writeCredentials(clientId, partnerIdentifier, existing.version(), Map.of(
                "client_id", requiredId(clientId, 128),
                "partner_identifier", requiredId(partnerIdentifier, 64),
                "current_secret", existing.currentSecret(),
                "pending_secret", secret.value(),
                "pending_correlation_id", correlation));
    }

    @Override public void requireAdopted(String clientId, String partnerIdentifier, String correlationId) {
        String client = requiredId(clientId, 128);
        String partner = requiredId(partnerIdentifier, 64);
        String correlation = requiredId(correlationId, 150);
        Map<String, Object> adoption = readData("/v1/" + mount + "/data/" + prefix
                + "/adoptions/" + encoded(partner) + "/" + encoded(client) + "/" + encoded(correlation));
        if (!Boolean.TRUE.equals(adoption.get("adopted"))
                || !client.equals(adoption.get("client_id"))
                || !partner.equals(adoption.get("partner_identifier"))
                || !correlation.equals(adoption.get("correlation_id"))
                || !(adoption.get("adopted_by") instanceof String actor) || actor.isBlank())
            throw conflict();
        // The authenticated Vault administrator's write policy is the authorization boundary.
        // The administrator attests to actual partner adoption outside this API.
    }

    @Override public SecretValue pending(String clientId, String partnerIdentifier, String correlationId) {
        CredentialState state = readCredentials(clientId, partnerIdentifier);
        if (!requiredId(correlationId, 150).equals(state.pendingCorrelation()) || state.pendingSecret().isBlank())
            throw conflict();
        return new SecretValue(state.pendingSecret());
    }

    @Override public void promote(String clientId, String partnerIdentifier, String correlationId) {
        requireAdopted(clientId, partnerIdentifier, correlationId);
        CredentialState existing = readCredentials(clientId, partnerIdentifier);
        if (!requiredId(correlationId, 150).equals(existing.pendingCorrelation())
                || existing.pendingSecret().isBlank()) throw conflict();
        // A single CAS-protected KV document makes the promotion atomic (no two-key swap).
        writeCredentials(clientId, partnerIdentifier, existing.version(), Map.of(
                "client_id", requiredId(clientId, 128),
                "partner_identifier", requiredId(partnerIdentifier, 64),
                "current_secret", existing.pendingSecret(),
                "pending_secret", "",
                "pending_correlation_id", ""));
    }

    private CredentialState readCredentials(String clientId, String partnerIdentifier) {
        String client = requiredId(clientId, 128);
        String partner = requiredId(partnerIdentifier, 64);
        String path = credentialsPath(client, partner);
        try {
            Map<String, Object> response = get(path);
            Map<String, Object> dataEnvelope = nested(response, "data");
            Map<String, Object> fields = nested(dataEnvelope, "data");
            Map<String, Object> metadata = nested(dataEnvelope, "metadata");
            Object version = metadata.get("version");
            if (!(version instanceof Number number) || number.intValue() < 1
                    || !client.equals(fields.get("client_id"))
                    || !partner.equals(fields.get("partner_identifier"))
                    || !(fields.get("current_secret") instanceof String current) || current.isBlank())
                throw unavailable();
            String pending = optional(fields.get("pending_secret"));
            String correlation = optional(fields.get("pending_correlation_id"));
            if (pending.isBlank() != correlation.isBlank()) throw unavailable();
            return new CredentialState(number.intValue(), current, pending, correlation);
        } catch (RestClientException ex) {
            throw unavailable();
        }
    }

    private Map<String, Object> readData(String path) {
        try { return nested(nested(get(path), "data"), "data"); }
        catch (RestClientException ex) { throw unavailable(); }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> get(String path) {
        Map<?, ?> result = http.get().uri(path)
                .headers(h -> h.set("X-Vault-Token", login()))
                .retrieve().body(Map.class);
        if (result == null) throw unavailable();
        return (Map<String, Object>) result;
    }

    private void writeCredentials(String client, String partner, int cas, Map<String, Object> data) {
        try {
            http.post().uri(credentialsPath(client, partner))
                    .headers(h -> h.set("X-Vault-Token", login()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("options", Map.of("cas", cas), "data", data))
                    .retrieve().toBodilessEntity();
        } catch (RestClientException ex) {
            // Unknown outcome: caller persists its in-flight state; never retry the POST.
            throw unavailable();
        }
    }

    @SuppressWarnings("unchecked")
    private String login() {
        try {
            Map<?, ?> result = http.post().uri("/v1/auth/approle/login")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("role_id", roleId, "secret_id", secretId))
                    .retrieve().body(Map.class);
            if (result == null || !(result.get("auth") instanceof Map<?, ?> auth)
                    || !(auth.get("client_token") instanceof String token) || token.isBlank())
                throw unavailable();
            return token;
        } catch (RestClientException ex) {
            throw unavailable();
        }
    }

    private String credentialsPath(String client, String partner) {
        return "/v1/" + mount + "/data/" + prefix + "/credentials/"
                + encoded(requiredId(partner, 64)) + "/" + encoded(requiredId(client, 128));
    }

    private static String optional(Object value) {
        if (value == null) return "";
        if (!(value instanceof String text)) throw unavailable();
        return text;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> nested(Map<String, Object> parent, String key) {
        Object inner = parent.get(key);
        if (!(inner instanceof Map<?, ?> value)) throw unavailable();
        return (Map<String, Object>) value;
    }

    private static String requiredId(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max
                || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid Vault identity key");
        return value;
    }

    private static String encoded(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String safePath(String path) {
        if (path == null || !path.matches("[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)*"))
            throw invalidConfiguration();
        return path;
    }

    private static String secretSetting(String value) {
        if (value == null || value.isBlank()) throw invalidConfiguration();
        return value;
    }

    private static IllegalStateException invalidConfiguration() {
        return new IllegalStateException("Invalid M2M Vault configuration");
    }
    private static IllegalStateException unavailable() {
        return new IllegalStateException("M2M Vault state unavailable or unconfirmed");
    }
    private static IllegalStateException conflict() {
        return new IllegalStateException("M2M Vault rotation state conflict");
    }

    private record CredentialState(int version, String currentSecret, String pendingSecret,
            String pendingCorrelation) {}
}
