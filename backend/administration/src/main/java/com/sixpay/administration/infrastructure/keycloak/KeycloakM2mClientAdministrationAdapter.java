package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.model.KeycloakM2mClientView;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Keycloak provider details are owned by Administration, not by shared Integration. */
public final class KeycloakM2mClientAdministrationAdapter implements KeycloakM2mClientAdministrationPort {
    private static final String MARKER = "sixpay.prov2.managed";
    private final KeycloakM2mAdminSettings settings;
    private final RestClient http;

    public KeycloakM2mClientAdministrationAdapter(KeycloakM2mAdminSettings settings) {
        this.settings = settings;
        var requestFactory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build());
        requestFactory.setReadTimeout(Duration.ofSeconds(7));
        this.http = RestClient.builder().baseUrl(settings.baseUri().toString())
                .requestFactory(requestFactory).build();
    }

    @Override public Optional<KeycloakM2mClientView> findExact(String clientId) {
        String id = validClientId(clientId);
        Map<String, Object> found = lookup(id, accessToken());
        return Optional.ofNullable(found).map(this::view);
    }

    @Override public boolean isOwnedEnabledAndScopeRestricted(String clientId) {
        String id = validClientId(clientId);
        if (id.equals(settings.adminClientId())) return false;
        Map<String, Object> existing = lookup(id, accessToken());
        return existing != null && owned(existing)
                && Boolean.TRUE.equals(existing.get("enabled"))
                && Boolean.FALSE.equals(existing.get("fullScopeAllowed"))
                && existing.get("defaultClientScopes") instanceof List<?> defaults && defaults.isEmpty()
                && existing.get("optionalClientScopes") instanceof List<?> optional && optional.isEmpty()
                && Boolean.TRUE.equals(existing.get("serviceAccountsEnabled"))
                && Boolean.FALSE.equals(existing.get("publicClient"));
    }

    @Override public KeycloakM2mClientView createDisabled(String clientId) {
        String id = validClientId(clientId);
        if (id.equals(settings.adminClientId())) throw failure(KeycloakM2mAdminException.Category.FORBIDDEN);
        String token = accessToken();
        Map<String, Object> existing = lookup(id, token);
        if (existing != null) {
            if (!owned(existing) || Boolean.TRUE.equals(existing.get("enabled")))
                throw failure(KeycloakM2mAdminException.Category.CONFLICT);
            return view(existing);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("clientId", id);
        body.put("protocol", "openid-connect");
        body.put("enabled", false);
        body.put("publicClient", false);
        body.put("serviceAccountsEnabled", true);
        body.put("standardFlowEnabled", false);
        body.put("implicitFlowEnabled", false);
        body.put("directAccessGrantsEnabled", false);
        body.put("authorizationServicesEnabled", false);
        body.put("fullScopeAllowed", false);
        body.put("defaultClientScopes", List.of());
        body.put("optionalClientScopes", List.of());
        body.put("attributes", Map.of(MARKER, "true"));
        try {
            http.post().uri(adminClientsPath()).headers(h -> h.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity();
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 409) {
                var reloaded = lookup(id, token);
                if (reloaded != null && owned(reloaded) && Boolean.FALSE.equals(reloaded.get("enabled"))) return view(reloaded);
                throw failure(KeycloakM2mAdminException.Category.CONFLICT);
            }
            if (ex.getStatusCode().is5xxServerError() || ex.getStatusCode().value() == 429) {
                try {
                    var reloaded = lookup(id, token);
                    if (reloaded != null && owned(reloaded) && Boolean.FALSE.equals(reloaded.get("enabled"))) return view(reloaded);
                } catch (RuntimeException ignored) { /* retain unknown outcome */ }
                throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
            }
            throw classified(ex);
        } catch (RestClientException ex) {
            // Outcome may be unknown: only a read, never a repeated POST.
            try {
                var reloaded = lookup(id, token);
                if (reloaded != null && owned(reloaded) && Boolean.FALSE.equals(reloaded.get("enabled"))) return view(reloaded);
            } catch (RuntimeException ignored) { /* retain unknown outcome */ }
            throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
        }
        var reloaded = lookup(id, token);
        if (reloaded == null || !owned(reloaded) || !Boolean.FALSE.equals(reloaded.get("enabled")))
            throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
        return view(reloaded);
    }

    @Override public KeycloakM2mClientView disable(String clientId) {
        String id = validClientId(clientId);
        if (id.equals(settings.adminClientId())) throw failure(KeycloakM2mAdminException.Category.FORBIDDEN);
        String token = accessToken();
        Map<String, Object> existing = lookup(id, token);
        if (existing == null || !owned(existing)) throw failure(KeycloakM2mAdminException.Category.FORBIDDEN);
        if (Boolean.FALSE.equals(existing.get("enabled"))) return view(existing);
        Object uuid = existing.get("id");
        if (!(uuid instanceof String str) || !str.matches("[a-zA-Z0-9-]{16,64}"))
            throw failure(KeycloakM2mAdminException.Category.PROVIDER_FAILURE);
        // Do not send a full arbitrary provider representation back to Keycloak.
        Map<String, Object> update = Map.of("id", uuid, "clientId", id, "enabled", false);
        try {
            http.put().uri(adminClientsPath() + "/" + str).headers(h -> h.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON).body(update).retrieve().toBodilessEntity();
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().is5xxServerError() || ex.getStatusCode().value() == 429) {
                try {
                    var reloaded = lookup(id, token);
                    if (reloaded != null && owned(reloaded) && Boolean.FALSE.equals(reloaded.get("enabled"))) return view(reloaded);
                } catch (RuntimeException ignored) { /* retain unknown outcome */ }
                throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
            }
            throw classified(ex);
        } catch (RestClientException ex) {
            try {
                var reloaded = lookup(id, token);
                if (reloaded != null && owned(reloaded) && Boolean.FALSE.equals(reloaded.get("enabled"))) return view(reloaded);
            } catch (RuntimeException ignored) { /* retain unknown outcome */ }
            throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
        }
        Map<String, Object> result = lookup(id, token);
        if (result == null || !owned(result) || !Boolean.FALSE.equals(result.get("enabled")))
            throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
        return view(result);
    }

    @Override public KeycloakM2mClientView enable(String clientId) {
        String id = validClientId(clientId);
        if (id.equals(settings.adminClientId())) throw failure(KeycloakM2mAdminException.Category.FORBIDDEN);
        String token = accessToken();
        Map<String, Object> existing = lookup(id, token);
        if (existing == null || !owned(existing)) throw failure(KeycloakM2mAdminException.Category.FORBIDDEN);
        // No implicit inherited Payment scopes and no broad full-scope authority.
        if (!Boolean.FALSE.equals(existing.get("fullScopeAllowed"))
                || !List.of().equals(existing.get("defaultClientScopes"))
                || !List.of().equals(existing.get("optionalClientScopes"))) {
            throw failure(KeycloakM2mAdminException.Category.CONFLICT);
        }
        if (Boolean.TRUE.equals(existing.get("enabled"))) return view(existing);
        Object uuid = existing.get("id");
        if (!(uuid instanceof String str) || !str.matches("[a-zA-Z0-9-]{16,64}"))
            throw failure(KeycloakM2mAdminException.Category.PROVIDER_FAILURE);
        Map<String, Object> update = Map.of("id", uuid, "clientId", id, "enabled", true);
        try {
            http.put().uri(adminClientsPath() + "/" + str).headers(h -> h.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON).body(update).retrieve().toBodilessEntity();
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().is5xxServerError() || ex.getStatusCode().value() == 429)
                throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
            throw classified(ex);
        } catch (RestClientException ex) {
            throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
        }
        var verified = lookup(id, token);
        if (verified == null || !owned(verified) || !Boolean.TRUE.equals(verified.get("enabled")))
            throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
        return view(verified);
    }

    private String accessToken() {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> response = http.post()
                    .uri("/realms/" + settings.realm() + "/protocol/openid-connect/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body("grant_type=client_credentials&client_id=" + enc(settings.adminClientId())
                            + "&client_secret=" + enc(settings.adminClientSecret()))
                    .retrieve().body(Map.class);
            if (response == null || !(response.get("access_token") instanceof String token) || token.isBlank())
                throw failure(KeycloakM2mAdminException.Category.UNAUTHORIZED);
            return token;
        } catch (RestClientResponseException ex) { throw classified(ex); }
          catch (RestClientException ex) { throw failure(KeycloakM2mAdminException.Category.PROVIDER_FAILURE); }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> lookup(String id, String token) {
        try {
            List<?> result = http.get().uri(u -> u.path(adminClientsPath())
                    .queryParam("clientId", id).queryParam("search", "false").build())
                    .headers(h -> h.setBearerAuth(token)).retrieve().body(List.class);
            if (result == null) throw failure(KeycloakM2mAdminException.Category.PROVIDER_FAILURE);
            Map<String, Object> match = null;
            for (Object item : result) {
                if (!(item instanceof Map<?, ?> candidate) || !id.equals(candidate.get("clientId"))) continue;
                if (match != null) throw failure(KeycloakM2mAdminException.Category.CONFLICT);
                match = (Map<String, Object>) candidate;
            }
            return match;
        } catch (RestClientResponseException ex) { throw classified(ex); }
          catch (RestClientException ex) { throw failure(KeycloakM2mAdminException.Category.PROVIDER_FAILURE); }
    }

    private boolean owned(Map<String, Object> value) {
        Object attributes = value.get("attributes");
        return attributes instanceof Map<?, ?> attrs && "true".equals(attrs.get(MARKER));
    }
    private KeycloakM2mClientView view(Map<String, Object> value) {
        return new KeycloakM2mClientView((String) value.get("clientId"), Boolean.TRUE.equals(value.get("enabled")));
    }
    private String adminClientsPath() { return "/admin/realms/" + settings.realm() + "/clients"; }
    private static String enc(String str) {
        return java.net.URLEncoder.encode(str, java.nio.charset.StandardCharsets.UTF_8);
    }
    private static String validClientId(String raw) {
        if (raw == null || raw.length() > 128 || !raw.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}"))
            throw failure(KeycloakM2mAdminException.Category.INVALID_CONFIGURATION);
        return raw;
    }
    private static KeycloakM2mAdminException classified(RestClientResponseException ex) {
        int status = ex.getStatusCode().value();
        if (status == 401) return failure(KeycloakM2mAdminException.Category.UNAUTHORIZED);
        if (status == 403) return failure(KeycloakM2mAdminException.Category.FORBIDDEN);
        if (status == 409) return failure(KeycloakM2mAdminException.Category.CONFLICT);
        return failure(KeycloakM2mAdminException.Category.PROVIDER_FAILURE);
    }
    private static KeycloakM2mAdminException failure(KeycloakM2mAdminException.Category category) {
        return new KeycloakM2mAdminException(category);
    }
}
