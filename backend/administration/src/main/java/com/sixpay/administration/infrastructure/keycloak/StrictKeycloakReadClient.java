package com.sixpay.administration.infrastructure.keycloak;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** Shared strict read transport. Each caller retains its own credentials,
 * HTTP client, error mapping, authorization checks and proof semantics. */
final class StrictKeycloakReadClient {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final KeycloakM2mAdminSettings settings;
    private final RestClient http;
    private final Supplier<? extends RuntimeException> invalidResponse;
    private final Supplier<? extends RuntimeException> invalidToken;

    StrictKeycloakReadClient(KeycloakM2mAdminSettings settings, RestClient http,
            Supplier<? extends RuntimeException> invalidResponse,
            Supplier<? extends RuntimeException> invalidToken) {
        this.settings = Objects.requireNonNull(settings);
        this.http = Objects.requireNonNull(http);
        this.invalidResponse = Objects.requireNonNull(invalidResponse);
        this.invalidToken = Objects.requireNonNull(invalidToken);
    }

    String token() {
        Object body = parse(http.post().uri("/realms/" + settings.realm() + "/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).accept(MediaType.APPLICATION_JSON)
                .body("grant_type=client_credentials&client_id=" + enc(settings.adminClientId())
                        + "&client_secret=" + enc(settings.adminClientSecret()))
                .retrieve().toEntity(String.class));
        if (!(body instanceof Map<?, ?> value) || !(value.get("access_token") instanceof String token)
                || token.isBlank() || token.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))) {
            throw invalidToken.get();
        }
        return token;
    }

    List<?> exact(String id, String token) {
        Object body = parse(http.get().uri(u -> u.path(clientsPath())
                .queryParam("clientId", id).queryParam("search", "false").build())
                .headers(h -> h.setBearerAuth(token)).accept(MediaType.APPLICATION_JSON)
                .retrieve().toEntity(String.class));
        if (!(body instanceof List<?> result)) throw invalidResponse.get();
        return result;
    }

    Object read(String path, String token) {
        return parse(http.get().uri(path).headers(h -> h.setBearerAuth(token))
                .accept(MediaType.APPLICATION_JSON).retrieve().toEntity(String.class));
    }

    private Object parse(ResponseEntity<String> response) {
        MediaType type = response.getHeaders().getContentType();
        String body = response.getBody();
        if (response.getStatusCode().value() != 200 || type == null
                || !MediaType.APPLICATION_JSON.isCompatibleWith(type) || body == null || body.isBlank()) {
            throw invalidResponse.get();
        }
        return JSON.readValue(body, Object.class);
    }

    String clientsPath() { return "/admin/realms/" + settings.realm() + "/clients"; }
    private static String enc(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
}
