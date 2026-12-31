package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.administration.application.port.output.KeycloakM2mSecretRotationPort;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Keycloak 26.8.1 local-only, owned and fail-closed. No credential in exceptions/logs. */
public final class KeycloakM2mSecretRotationAdapter implements KeycloakM2mSecretRotationPort {
    private final KeycloakM2mAdminSettings settings;
    private final KeycloakM2mClientAdministrationPort ownership;
    private final RestClient http;

    public KeycloakM2mSecretRotationAdapter(KeycloakM2mAdminSettings settings,
            KeycloakM2mClientAdministrationPort ownership) {
        this.settings = Objects.requireNonNull(settings);
        this.ownership = Objects.requireNonNull(ownership);
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(Duration.ofSeconds(7));
        http = RestClient.builder().baseUrl(settings.baseUri().toString()).requestFactory(factory).build();
    }

    @Override public SecretValue generate(String clientId) {
        return generateAt(secretPath(clientId, null));
    }
    @Override public SecretValue generate(String clientId, java.util.Set<String> scopes) {
        return generateAt(secretPath(clientId, Objects.requireNonNull(scopes)));
    }
    private SecretValue generateAt(String path) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = http.post().uri(path)
                    .headers(h -> h.setBearerAuth(adminToken())).retrieve().body(Map.class);
            if (result == null || !(result.get("value") instanceof String value) || value.isBlank())
                throw new IllegalStateException("Provider rotation response unconfirmed");
            return new SecretValue(value);
        } catch (RestClientException failure) {
            // A failed POST can be a completed mutation. Never replay automatically.
            throw new IllegalStateException("Provider rotation outcome unknown");
        }
    }

    @Override public void invalidatePrevious(String clientId) {
        invalidateAt(secretPath(clientId, null) + "/rotated");
    }
    @Override public void invalidatePrevious(String clientId, java.util.Set<String> scopes) {
        invalidateAt(secretPath(clientId, Objects.requireNonNull(scopes)) + "/rotated");
    }
    private void invalidateAt(String path) {
        try {
            http.delete().uri(path).headers(h -> h.setBearerAuth(adminToken()))
                    .retrieve().toBodilessEntity();
        } catch (RestClientException failure) {
            throw new IllegalStateException("Provider finalization outcome unknown");
        }
    }

    @Override public boolean authenticates(String clientId, SecretValue secret) {
        validClient(clientId);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = http.post().uri(tokenPath())
                    .headers(h -> h.setBasicAuth(clientId, secret.value()))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body("grant_type=client_credentials").retrieve().body(Map.class);
            return response != null && response.get("access_token") instanceof String token && !token.isBlank();
        } catch (RestClientResponseException rejected) {
            if (rejected.getStatusCode().value() == 400 || rejected.getStatusCode().value() == 401) return false;
            throw new IllegalStateException("Provider authentication result unavailable");
        } catch (RestClientException failure) {
            throw new IllegalStateException("Provider authentication result unavailable");
        }
    }

    private String secretPath(String client, java.util.Set<String> scopes) {
        String id = validClient(client);
        if (id.equals(settings.adminClientId()) || !(scopes == null
                ? ownership.isOwnedEnabledAndScopeRestricted(id)
                : ownership.isProjectionCompliant(id, true, scopes)))
            throw new IllegalStateException("Unapproved Keycloak client");
        String token = adminToken();
        try {
            List<?> result = http.get().uri(u -> u.path(adminClientsPath())
                    .queryParam("clientId", id).queryParam("search", "false").build())
                    .headers(h -> h.setBearerAuth(token)).retrieve().body(List.class);
            if (result == null) throw new IllegalStateException("Provider lookup unavailable");
            String uuid = null;
            for (var item : result) {
                if (!(item instanceof Map<?, ?> match) || !id.equals(match.get("clientId"))) continue;
                if (uuid != null || !(match.get("id") instanceof String candidate)
                        || !candidate.matches("[A-Za-z0-9-]{16,64}"))
                    throw new IllegalStateException("Ambiguous provider ownership");
                uuid = candidate;
            }
            if (uuid == null) throw new IllegalStateException("Provider client missing");
            return adminClientsPath() + "/" + uuid + "/client-secret";
        } catch (RestClientException failure) {
            throw new IllegalStateException("Provider lookup unavailable");
        }
    }

    private String adminToken() {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = http.post().uri(tokenPath())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body("grant_type=client_credentials&client_id=" + enc(settings.adminClientId())
                            + "&client_secret=" + enc(settings.adminClientSecret()))
                    .retrieve().body(Map.class);
            if (response == null || !(response.get("access_token") instanceof String token) || token.isBlank())
                throw new IllegalStateException("Admin token unavailable");
            return token;
        } catch (RestClientException failure) {
            throw new IllegalStateException("Admin token unavailable");
        }
    }

    private String adminClientsPath() { return "/admin/realms/" + settings.realm() + "/clients"; }
    private String tokenPath() { return "/realms/" + settings.realm() + "/protocol/openid-connect/token"; }
    private static String enc(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }
    private static String validClient(String value) {
        if (value == null || !value.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))
            throw new IllegalArgumentException("Invalid clientId");
        return value;
    }
}
