package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.model.KeycloakM2mClientView;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.administration.application.port.output.KeycloakM2mEntitlementProjectionPort;
import com.sixpay.security.authorization.M2mEntitlementCatalog;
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
public final class KeycloakM2mClientAdministrationAdapter implements KeycloakM2mClientAdministrationPort, KeycloakM2mEntitlementProjectionPort, com.sixpay.administration.application.port.output.M2mRevocationObservationPort {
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

    // Shares settings/transport only. Legacy lookup behavior is deliberately unchanged.
    com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort revocationConfinement(
            com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort independent) {
        return new KeycloakM2mRevocationConfinementAdapter(settings, http, independent);
    }

    @Override public com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.Observation observe(String clientId) {
        return observeRevocation(clientId);
    }

    private com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.Observation observeRevocation(String clientId) {
        // Bounded strict read only. No independent visibility or ownership history is inferred.
        try {
            String id = validClientId(clientId);
            if (id.equals(settings.adminClientId())) return com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.Observation.UNKNOWN;
            var reader = new StrictKeycloakReadClient(settings, http,
                    () -> new IllegalStateException("Invalid provider observation"),
                    () -> new IllegalStateException("Invalid provider token"));
            String token = reader.token();
            var matches = reader.exact(id, token);
            // An empty result is not authoritative absence without visibility proof.
            if (matches.size() != 1 || !(matches.getFirst() instanceof Map<?, ?> client)
                    || !id.equals(client.get("clientId")) || !(client.get("id") instanceof String rawId)
                    || !rawId.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))
                return com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.Observation.UNKNOWN;
            if (Boolean.TRUE.equals(client.get("enabled"))) return com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.Observation.ACTIVE;
            if (Boolean.FALSE.equals(client.get("enabled")) && client.get("attributes") instanceof Map<?, ?> attrs
                    && "true".equals(attrs.get(MARKER))) {
                Object direct = reader.read(reader.clientsPath() + "/" + rawId, token);
                if (direct instanceof Map<?, ?> details && id.equals(details.get("clientId"))
                        && rawId.equals(details.get("id")) && Boolean.FALSE.equals(details.get("enabled"))
                        && details.get("attributes") instanceof Map<?, ?> directAttrs && "true".equals(directAttrs.get(MARKER)))
                    return com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.Observation.DISABLED;
            }
        } catch (RuntimeException unavailable) { /* sanitized diagnostic only */ }
        return com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.Observation.UNKNOWN;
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
            return confirmedDisabled(existing, token);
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
        body.put("attributes", Map.of(MARKER, "true",
                "client_credentials.use_refresh_token", "false"));
        body.put("protocolMappers", List.of(audienceMapper()));
        boolean created;
        try {
            created = http.post().uri(adminClientsPath()).headers(h -> h.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity()
                    .getStatusCode().value() == 201;
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 409) {
                var reloaded = lookup(id, token);
                if (reloaded != null && owned(reloaded) && Boolean.FALSE.equals(reloaded.get("enabled"))) return confirmedDisabled(reloaded, token);
                throw failure(KeycloakM2mAdminException.Category.CONFLICT);
            }
            if (ex.getStatusCode().is5xxServerError() || ex.getStatusCode().value() == 429) {
                try {
                    var reloaded = lookup(id, token);
                    if (reloaded != null && owned(reloaded) && Boolean.FALSE.equals(reloaded.get("enabled"))) return confirmedDisabled(reloaded, token);
                } catch (RuntimeException ignored) { /* retain unknown outcome */ }
                throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
            }
            throw classified(ex);
        } catch (RestClientException ex) {
            // Outcome may be unknown: only a read, never a repeated POST.
            try {
                var reloaded = lookup(id, token);
                if (reloaded != null && owned(reloaded) && Boolean.FALSE.equals(reloaded.get("enabled"))) return confirmedDisabled(reloaded, token);
            } catch (RuntimeException ignored) { /* retain unknown outcome */ }
            throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
        }
        var reloaded = lookup(id, token);
        if (reloaded == null || !owned(reloaded) || !Boolean.FALSE.equals(reloaded.get("enabled")))
            throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
        if (created) reloaded = normalizeNewClientDefaultScope(id, reloaded, token);
        return confirmedDisabled(reloaded, token);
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
        if (!audienceCompliant(existing, token))
            throw failure(KeycloakM2mAdminException.Category.CONFLICT);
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
        if (verified == null || !Boolean.TRUE.equals(verified.get("enabled")) || !audienceCompliant(verified, token))
            throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
        return view(verified);
    }

    @Override public boolean isProjectionCompliant(String clientId, boolean enabled, java.util.Set<String> scopes) {
        String id = validClientId(clientId);
        if (id.equals(settings.adminClientId())) return false;
        var expected = M2mEntitlementCatalog.validate(scopes);
        String token = accessToken();
        var client = lookup(id, token);
        if (client == null || !Boolean.valueOf(enabled).equals(client.get("enabled"))) return false;
        try {
            if (expected.isEmpty()) {
                if (!audienceCompliant(client, token)) return false;
                String uuid = projectionClientUuid(client);
                return associationList(uuid, "default-client-scopes", token).isEmpty()
                        && associationList(uuid, "optional-client-scopes", token).isEmpty();
            }
            var catalog = scopeCatalog(token);
            verifyProjection(id, projectionClientUuid(client), enabled, token, catalog, expected);
            return true;
        } catch (ProjectionException ex) { return false; }
          catch (RestClientException ex) { throw failure(KeycloakM2mAdminException.Category.PROVIDER_FAILURE); }
    }

    @Override public KeycloakM2mClientView enable(String clientId, java.util.Set<String> scopes) {
        var expected = M2mEntitlementCatalog.validate(scopes);
        String id = validClientId(clientId);
        if (id.equals(settings.adminClientId())) throw failure(KeycloakM2mAdminException.Category.FORBIDDEN);
        String token = accessToken();
        String uuid;
        Map<String, String> catalog;
        try {
            var client = lookup(id, token);
            uuid = projectionClientUuid(client);
            catalog = expected.isEmpty() ? Map.of() : scopeCatalog(token);
            // A new activation is not a replay of an already enabled provider client.
            verifyActivationProjection(id, uuid, false, token, catalog, expected);
        } catch (ProjectionException ex) {
            throw failure(KeycloakM2mAdminException.Category.CONFLICT);
        } catch (RestClientException ex) {
            throw failure(KeycloakM2mAdminException.Category.PROVIDER_FAILURE);
        }
        try {
            http.put().uri(adminClientsPath()+"/"+uuid).headers(h -> h.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("id", uuid, "clientId", id, "enabled", true)).retrieve().toBodilessEntity();
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().is5xxServerError() || ex.getStatusCode().value() == 429)
                throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
            throw classified(ex);
        } catch (RestClientException ex) {
            throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
        }
        try {
            verifyActivationProjection(id, uuid, true, token, catalog, expected);
        } catch (RuntimeException ex) {
            // A mutation has already been attempted; no verified success or replay.
            throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
        }
        return new KeycloakM2mClientView(id, true);
    }

    private void verifyActivationProjection(String id, String uuid, boolean enabled, String token,
            Map<String, String> catalog, java.util.Set<String> expected) {
        if (!expected.isEmpty()) {
            verifyProjection(id, uuid, enabled, token, catalog, expected);
            return;
        }
        // Zero entitlements need no realm catalogue, but do require exact associations.
        var client = lookup(id, token);
        if (!uuid.equals(projectionClientUuid(client))
                || !Boolean.valueOf(enabled).equals(client.get("enabled"))
                || !audienceCompliant(client, token)
                || !associationList(uuid, "default-client-scopes", token).isEmpty()
                || !associationList(uuid, "optional-client-scopes", token).isEmpty())
            throw projectionDrift();
    }

    private static final String AUDIENCE_MAPPER = "sixpay-api-audience";

    private Map<String, Object> audienceMapper() {
        return Map.of("name", AUDIENCE_MAPPER, "protocol", "openid-connect",
                "protocolMapper", "oidc-audience-mapper", "config", Map.of(
                    "included.custom.audience", settings.audience(),
                    "access.token.claim", "true", "id.token.claim", "false"));
    }

    private boolean restricted(Map<String, Object> client) {
        return restrictedCore(client) && List.of().equals(client.get("optionalClientScopes"));
    }

    private boolean restrictedCore(Map<String, Object> client) {
        return owned(client) && "openid-connect".equals(client.get("protocol"))
                && Boolean.FALSE.equals(client.get("publicClient"))
                && Boolean.TRUE.equals(client.get("serviceAccountsEnabled"))
                && Boolean.FALSE.equals(client.get("fullScopeAllowed"))
                && Boolean.FALSE.equals(client.get("standardFlowEnabled"))
                && Boolean.FALSE.equals(client.get("implicitFlowEnabled"))
                && Boolean.FALSE.equals(client.get("directAccessGrantsEnabled"))
                && authorizationServicesDisabled(client)
                && List.of().equals(client.get("defaultClientScopes"));
    }

    // Keycloak 26.8.1 ModelToRepresentation only sets this flag when a
    // resource server exists. Absent/null is its disabled representation.
    private static boolean authorizationServicesDisabled(Map<String, Object> client) {
        Object enabled = client.get("authorizationServicesEnabled");
        return (enabled == null || Boolean.FALSE.equals(enabled))
                && client.get("authorizationSettings") == null;
    }

    private static boolean absentOrExpected(Map<?, ?> config, String key, String expected) {
        return !config.containsKey(key) || expected.equals(config.get(key));
    }

    private boolean audienceCompliant(Map<String, Object> client, String token) {
        return restricted(client) && mapperCompliant(client, token);
    }

    private boolean mapperCompliant(Map<String, Object> client, String token) {
        if (!(client.get("id") instanceof String uuid) || !uuid.matches("[a-zA-Z0-9-]{16,64}"))
            return false;
        try {
            List<?> mappers = http.get().uri(adminClientsPath() + "/" + uuid + "/protocol-mappers/models")
                    .headers(h -> h.setBearerAuth(token)).retrieve().body(List.class);
            if (mappers == null || mappers.size() != 1 || !(mappers.getFirst() instanceof Map<?, ?> mapper))
                return false;
            if (!AUDIENCE_MAPPER.equals(mapper.get("name")) || !"openid-connect".equals(mapper.get("protocol"))
                    || !"oidc-audience-mapper".equals(mapper.get("protocolMapper"))
                    || !(mapper.get("config") instanceof Map<?, ?> config)) return false;
            return settings.audience().equals(config.get("included.custom.audience"))
                    && "true".equals(config.get("access.token.claim"))
                    && "false".equals(config.get("id.token.claim"))
                    && !config.containsKey("included.client.audience")
                    && absentOrExpected(config, "introspection.token.claim", "true")
                    && absentOrExpected(config, "userinfo.token.claim", "false")
                    && absentOrExpected(config, "lightweight.claim", "false")
                    && config.keySet().stream().allMatch(k -> List.of("included.custom.audience",
                        "access.token.claim", "id.token.claim", "introspection.token.claim",
                        "userinfo.token.claim", "lightweight.claim").contains(k));
        } catch (RestClientResponseException ex) { throw classified(ex); }
          catch (RestClientException ex) { throw failure(KeycloakM2mAdminException.Category.PROVIDER_FAILURE); }
    }

    @Override public boolean isAudienceCompliant(String clientId) {
        String id = validClientId(clientId);
        if (id.equals(settings.adminClientId())) return false;
        String token = accessToken();
        var client = lookup(id, token);
        return client != null && audienceCompliant(client, token);
    }

    /** C.3-only path. Caller must hold the future durable inter-operation barrier.
     * No realm scope mutation, no repair of pre-existing drift, no retry. */
    @Override public java.util.Set<String> replace(String clientId, java.util.Set<String> expected,
            java.util.Set<String> desired) {
        String id = validClientId(clientId);
        var previous = M2mEntitlementCatalog.validate(expected);
        var target = M2mEntitlementCatalog.validate(desired);
        if (id.equals(settings.adminClientId())) throw projectionDrift();
        try {
            String token = accessToken();
            var catalog = scopeCatalog(token);
            var client = lookup(id, token);
            String uuid = projectionClientUuid(client);
            boolean enabled = Boolean.TRUE.equals(client.get("enabled"));
            var actual = new java.util.HashSet<>(previous);
            verifyProjection(id, uuid, enabled, token, catalog, actual);
            for (String scope : new java.util.TreeSet<>(previous)) {
                if (!target.contains(scope)) {
                    verifyProjection(id, uuid, enabled, token, catalog, actual);
                    changeAssociation(uuid, catalog.get(scope), token, false);
                    actual.remove(scope);
                    verifyProjection(id, uuid, enabled, token, catalog, actual);
                }
            }
            for (String scope : new java.util.TreeSet<>(target)) {
                if (!actual.contains(scope)) {
                    verifyProjection(id, uuid, enabled, token, catalog, actual);
                    changeAssociation(uuid, catalog.get(scope), token, true);
                    actual.add(scope);
                    verifyProjection(id, uuid, enabled, token, catalog, actual);
                }
            }
            verifyProjection(id, uuid, enabled, token, catalog, target);
            return java.util.Set.copyOf(target);
        } catch (KeycloakM2mAdminException | RestClientException ex) {
            // A provider refusal or uncertain write never proves a final state.
            throw new ProjectionException(Failure.UNKNOWN);
        }
    }

    private String projectionClientUuid(Map<String, Object> client) {
        if (client == null || !restrictedCore(client)
                || !(client.get("enabled") instanceof Boolean)
                || !(client.get("id") instanceof String uuid)
                || !uuid.matches("[a-zA-Z0-9-]{16,64}")) throw projectionDrift();
        return uuid;
    }

    private java.util.Map<String, String> scopeCatalog(String token) {
        List<?> values = http.get().uri("/admin/realms/" + settings.realm() + "/client-scopes")
                .headers(h -> h.setBearerAuth(token)).retrieve().body(List.class);
        if (values == null) throw new ProjectionException(Failure.UNKNOWN);
        var result = new java.util.HashMap<String, String>();
        var ids = new java.util.HashSet<String>();
        for (Object value : values) {
            if (!(value instanceof Map<?, ?> scope) || !(scope.get("name") instanceof String name))
                throw projectionDrift();
            if (!M2mEntitlementCatalog.contains(name)) continue;
            if (!(scope.get("id") instanceof String id) || !id.matches("[a-zA-Z0-9-]{16,64}")
                    || !"openid-connect".equals(scope.get("protocol"))
                    || !(scope.get("attributes") instanceof Map<?, ?> attributes)
                    || !"true".equals(attributes.get("include.in.token.scope"))
                    || (scope.get("protocolMappers") != null && !List.of().equals(scope.get("protocolMappers")))
                    || result.putIfAbsent(name, id) != null || !ids.add(id)) throw projectionDrift();
        }
        if (result.size() != M2mEntitlementCatalog.values().size()) throw projectionDrift();
        return java.util.Map.copyOf(result);
    }

    private void verifyProjection(String clientId, String uuid, boolean enabled, String token,
            Map<String, String> catalog, java.util.Set<String> expected) {
        var client = lookup(clientId, token);
        if (!uuid.equals(projectionClientUuid(client)) || !Boolean.valueOf(enabled).equals(client.get("enabled")) || !mapperCompliant(client, token)
                || !catalog.equals(scopeCatalog(token))) throw projectionDrift();
        Object listed = client.get("optionalClientScopes");
        if (!(listed instanceof List<?> names) || names.size() != expected.size()
                || !expected.equals(new java.util.HashSet<>(names))) throw projectionDrift();
        List<?> defaults = associationList(uuid, "default-client-scopes", token);
        if (!defaults.isEmpty()) throw projectionDrift();
        List<?> optionals = associationList(uuid, "optional-client-scopes", token);
        var observed = new java.util.HashSet<String>();
        for (Object value : optionals) {
            if (!(value instanceof Map<?, ?> scope) || !(scope.get("name") instanceof String name)
                    || !catalog.containsKey(name) || !catalog.get(name).equals(scope.get("id"))
                    || !observed.add(name)) throw projectionDrift();
        }
        if (!expected.equals(observed)) throw projectionDrift();
    }

    private List<?> associationList(String uuid, String kind, String token) {
        List<?> result = http.get().uri(adminClientsPath() + "/" + uuid + "/" + kind)
                .headers(h -> h.setBearerAuth(token)).retrieve().body(List.class);
        if (result == null) throw new ProjectionException(Failure.UNKNOWN);
        return result;
    }

    private void changeAssociation(String uuid, String scopeId, String token, boolean add) {
        String path = adminClientsPath() + "/" + uuid + "/optional-client-scopes/" + scopeId;
        if (add) http.put().uri(path).headers(h -> h.setBearerAuth(token)).retrieve().toBodilessEntity();
        else http.delete().uri(path).headers(h -> h.setBearerAuth(token)).retrieve().toBodilessEntity();
    }

    private static ProjectionException projectionDrift() { return new ProjectionException(Failure.DRIFT); }

    // Normalize only the known native association after a confirmed POST 201.
    private Map<String, Object> normalizeNewClientDefaultScope(String id,
            Map<String, Object> client, String token) {
        if (List.of().equals(client.get("defaultClientScopes"))) return client;
        if (!List.of("service_account").equals(client.get("defaultClientScopes"))
                || !id.equals(client.get("clientId"))
                || !Boolean.FALSE.equals(client.get("enabled"))
                || !(client.get("id") instanceof String uuid) || !canonicalUuid(uuid))
            throw failure(KeycloakM2mAdminException.Category.CONFLICT);
        var normalized = new LinkedHashMap<>(client);
        normalized.put("defaultClientScopes", List.of());
        if (!restricted(normalized) || !mapperCompliant(client, token))
            throw failure(KeycloakM2mAdminException.Category.CONFLICT);

        String path = adminClientsPath() + "/" + uuid + "/default-client-scopes";
        List<?> defaults = provisioningScopes(path, token);
        if (defaults.size() != 1 || !(defaults.getFirst() instanceof Map<?, ?> scope)
                || !"service_account".equals(scope.get("name"))
                || !(scope.get("id") instanceof String scopeId) || !canonicalUuid(scopeId)
                || !provisioningScopes(adminClientsPath() + "/" + uuid + "/optional-client-scopes", token).isEmpty())
            throw failure(KeycloakM2mAdminException.Category.CONFLICT);

        try {
            var response = http.delete().uri(path + "/" + scopeId)
                    .headers(h -> h.setBearerAuth(token)).retrieve().toBodilessEntity();
            if (response.getStatusCode().value() != 204)
                throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().is5xxServerError() || ex.getStatusCode().value() == 429)
                throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
            throw classified(ex);
        } catch (RestClientException ex) {
            throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
        }
        // No repeated DELETE, including after ambiguous or inconsistent readback.
        try {
            var verified = lookup(id, token);
            if (verified == null || !uuid.equals(verified.get("id"))
                    || !Boolean.FALSE.equals(verified.get("enabled"))
                    || !restricted(verified) || !mapperCompliant(verified, token)
                    || !provisioningScopes(path, token).isEmpty()
                    || !provisioningScopes(adminClientsPath() + "/" + uuid + "/optional-client-scopes", token).isEmpty())
                throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
            return verified;
        } catch (RuntimeException ex) {
            throw failure(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME);
        }
    }

    private List<?> provisioningScopes(String path, String token) {
        try {
            List<?> scopes = http.get().uri(path).headers(h -> h.setBearerAuth(token))
                    .retrieve().body(List.class);
            if (scopes == null) throw failure(KeycloakM2mAdminException.Category.PROVIDER_FAILURE);
            return scopes;
        } catch (RestClientResponseException ex) { throw classified(ex); }
          catch (RestClientException ex) { throw failure(KeycloakM2mAdminException.Category.PROVIDER_FAILURE); }
    }

    private static boolean canonicalUuid(String value) {
        return value.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    }

    private KeycloakM2mClientView confirmedDisabled(Map<String, Object> client, String token) {
        if (!Boolean.FALSE.equals(client.get("enabled")) || !audienceCompliant(client, token))
            throw failure(KeycloakM2mAdminException.Category.CONFLICT);
        return view(client);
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
