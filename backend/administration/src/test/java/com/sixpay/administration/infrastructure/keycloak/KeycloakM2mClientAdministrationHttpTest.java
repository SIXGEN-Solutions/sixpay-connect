package com.sixpay.administration.infrastructure.keycloak;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class KeycloakM2mClientAdministrationHttpTest {
    private static final String CLIENT = "test-machine-1";
    private static final String UUID = "01234567-89ab-cdef-0123-456789abcdef";
    private HttpServer server;
    private KeycloakM2mClientAdministrationAdapter adapter;
    private final AtomicInteger posts = new AtomicInteger();
    private final AtomicInteger puts = new AtomicInteger();
    private volatile boolean exists;
    private volatile boolean enabled;
    private volatile boolean managed = true;
    private volatile int createStatus = 201;
    private volatile boolean persistCreate = true;
    private volatile int lookupStatus = 200;
    private volatile String postedBody;
    private volatile boolean mapperPresent = true;
    private volatile String mapperJson = "[{\"id\":\"84429eac-f5c1-446c-ab02-eda09399237a\",\"name\":\"sixpay-api-audience\",\"protocol\":\"openid-connect\",\"protocolMapper\":\"oidc-audience-mapper\",\"consentRequired\":false,\"config\":{\"id.token.claim\":\"false\",\"access.token.claim\":\"true\",\"introspection.token.claim\":\"true\",\"included.custom.audience\":\"sixpay-api\",\"userinfo.token.claim\":\"false\"}}]";
    private volatile String authorizationField = "";
    private volatile String defaultScopes = "[]";
    private static final String SCOPE_UUID = "11234567-89ab-cdef-0123-456789abcdef";
    private final AtomicInteger deletes = new AtomicInteger();
    private volatile int deleteStatus = 204;
    private volatile boolean persistDelete = true;
    private volatile String associationOverride;
    private volatile String optionalAssociations = "[]";

    @BeforeEach void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/realms/sandbox/protocol/openid-connect/token",
                e -> reply(e, 200, "{\"access_token\":\"local-test-token\"}"));
        server.createContext("/admin/realms/sandbox/clients", this::clients);
        server.start();
        URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        adapter = new KeycloakM2mClientAdministrationAdapter(
                new KeycloakM2mAdminSettings(uri, "sandbox", "sandbox-admin", "local-only-secret"));
    }

    @AfterEach void teardown() {
        if (server != null) server.stop(0);
    }

    private void clients(HttpExchange e) throws IOException {
        String method = e.getRequestMethod();
        String path = e.getRequestURI().getPath();
        if ("GET".equals(method) && path.endsWith("/protocol-mappers/models")) {
            reply(e, 200, mapperPresent ? mapperJson : "[]");
        } else if ("GET".equals(method) && path.endsWith("/" + UUID + "/default-client-scopes")) {
            reply(e, 200, associationOverride != null ? associationOverride :
                    "[\"service_account\"]".equals(defaultScopes)
                    ? "[{\"id\":\"" + SCOPE_UUID + "\",\"name\":\"service_account\"}]" : "[]");
        } else if ("GET".equals(method) && path.endsWith("/" + UUID + "/optional-client-scopes")) {
            reply(e, 200, optionalAssociations);
        } else if ("DELETE".equals(method) && path.endsWith("/" + UUID + "/default-client-scopes/" + SCOPE_UUID)) {
            deletes.incrementAndGet();
            if (deleteStatus == 204 && persistDelete) defaultScopes = "[]";
            reply(e, deleteStatus, "");
        } else if ("GET".equals(method)) {
            if (lookupStatus != 200) {
                reply(e, lookupStatus, "{\"error\":\"stubbed\"}");
            } else if (e.getRequestURI().getRawQuery() != null
                    && e.getRequestURI().getRawQuery().contains("clientId=" + CLIENT)) {
                reply(e, 200, exists ? "[" + clientJson() + "]" : "[]");
            } else {
                reply(e, 200, "[]");
            }
        } else if ("POST".equals(method) && path.endsWith("/clients")) {
            posts.incrementAndGet();
            postedBody = new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (persistCreate && (createStatus == 201 || createStatus == 409 || createStatus >= 500)) {
                exists = true;
                enabled = false;
                managed = true;
            }
            reply(e, createStatus, "");
        } else if ("PUT".equals(method) && path.endsWith("/" + UUID)) {
            puts.incrementAndGet();
            String body = new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (body.contains("\"enabled\":false")) enabled = false;
            reply(e, 204, "");
        } else {
            reply(e, 404, "");
        }
    }

    private String clientJson() {
        return "{\"id\":\"" + UUID + "\",\"clientId\":\"" + CLIENT
                + "\",\"enabled\":" + enabled + ",\"protocol\":\"openid-connect\",\"publicClient\":false,\"serviceAccountsEnabled\":true,\"standardFlowEnabled\":false,\"implicitFlowEnabled\":false,\"directAccessGrantsEnabled\":false," + authorizationField + "\"fullScopeAllowed\":false,\"defaultClientScopes\":" + defaultScopes + ",\"optionalClientScopes\":[],\"attributes\":{\""
                + (managed ? "sixpay.prov2.managed" : "other.marker") + "\":\"true\"}}";
    }

    private static void reply(HttpExchange e, int code, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        try {
            if (bytes.length == 0) {
                e.sendResponseHeaders(code, -1);
            } else {
                e.getResponseHeaders().set("Content-Type", "application/json");
                e.sendResponseHeaders(code, bytes.length);
                e.getResponseBody().write(bytes);
            }
        } finally {
            e.close();
        }
    }

    private KeycloakM2mAdminException.Category category(Runnable action) {
        return assertThrows(KeycloakM2mAdminException.class, action::run).category();
    }

    @Test void createsDisabledWithRestrictedConfiguration() {
        var v = adapter.createDisabled(CLIENT);
        assertFalse(v.enabled());
        assertEquals(1, posts.get());
        assertTrue(postedBody.contains("\"enabled\":false"));
        assertTrue(postedBody.contains("\"fullScopeAllowed\":false"));
        assertTrue(postedBody.contains("\"defaultClientScopes\":[]"));
        assertFalse(postedBody.contains("payment.initiate"));
    }

    @Test void missingMapperOnExistingClientIsRejectedWithoutWrite() {
        exists = true;
        mapperPresent = false;
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT, category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(0, posts.get());
    }

    @Test void existingManagedDisabledIsReused() {
        exists = true;
        assertFalse(adapter.createDisabled(CLIENT).enabled());
        assertEquals(0, posts.get());
    }

    @Test void existingUnmanagedIsRejected() {
        exists = true;
        managed = false;
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT,
                category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(0, posts.get());
    }

    @Test void existingEnabledIsRejected() {
        exists = true;
        enabled = true;
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT,
                category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(0, posts.get());
    }

    @Test void provider403FailsClosed() {
        createStatus = 403;
        persistCreate = false;
        assertEquals(KeycloakM2mAdminException.Category.FORBIDDEN,
                category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(1, posts.get());
    }

    @Test void server503AfterWriteIsReconciledWithoutDuplicatePost() {
        createStatus = 503;
        assertFalse(adapter.createDisabled(CLIENT).enabled());
        assertEquals(1, posts.get());
    }

    @Test void server503WithoutWriteReturnsUnknownOutcome() {
        createStatus = 503;
        persistCreate = false;
        assertEquals(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME,
                category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(1, posts.get());
    }

    @Test void conflict409IsReconciled() {
        createStatus = 409;
        assertFalse(adapter.createDisabled(CLIENT).enabled());
        assertEquals(1, posts.get());
    }

    @Test void lookup401PreventsWrite() {
        lookupStatus = 401;
        assertEquals(KeycloakM2mAdminException.Category.UNAUTHORIZED,
                category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(0, posts.get());
    }

    @Test void managedClientCanBeDisabled() {
        exists = true;
        enabled = true;
        assertFalse(adapter.disable(CLIENT).enabled());
        assertEquals(1, puts.get());
    }

    @Test void unmanagedClientCannotBeDisabled() {
        exists = true;
        enabled = true;
        managed = false;
        assertEquals(KeycloakM2mAdminException.Category.FORBIDDEN,
                category(() -> adapter.disable(CLIENT)));
        assertEquals(0, puts.get());
    }

    @Test void keycloak2681RepresentationWithOmittedAuthorizationFlagIsReused() {
        exists = true;
        assertTrue(adapter.isAudienceCompliant(CLIENT));
        assertFalse(adapter.createDisabled(CLIENT).enabled());
        assertEquals(0, posts.get());
        assertEquals(0, puts.get());
    }

    @Test void nullableOrExplicitFalseAuthorizationFlagIsAccepted() {
        exists = true;
        for (String value : new String[]{"null", "false"}) {
            authorizationField = "\"authorizationServicesEnabled\":" + value + ",";
            assertTrue(adapter.isAudienceCompliant(CLIENT));
        }
    }

    @Test void malformedOrEnabledAuthorizationAndSettingsAreRejected() {
        exists = true;
        for (String value : new String[]{"true", "\"false\"", "0", "{}"}) {
            authorizationField = "\"authorizationServicesEnabled\":" + value + ",";
            assertEquals(KeycloakM2mAdminException.Category.CONFLICT,
                    category(() -> adapter.createDisabled(CLIENT)));
        }
        authorizationField = "\"authorizationSettings\":{},";
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT,
                category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(0, posts.get());
        assertEquals(0, puts.get());
    }

    @Test void divergentMapperValuesAndUnknownPropertiesRemainRejected() {
        exists = true;
        String observed = mapperJson;
        for (String changed : new String[]{
                observed.replace("\"sixpay-api\"", "\"other-api\""),
                observed.replace("\"id.token.claim\":\"false\"", "\"id.token.claim\":\"true\""),
                observed.replace("\"access.token.claim\":\"true\"", "\"access.token.claim\":\"false\""),
                observed.replace("\"userinfo.token.claim\":\"false\"", "\"userinfo.token.claim\":\"true\""),
                observed.replace("\"introspection.token.claim\":\"true\"", "\"introspection.token.claim\":\"false\""),
                observed.replace("\"config\":{", "\"config\":{\"lightweight.claim\":\"true\","),
                observed.replace("\"config\":{", "\"config\":{\"unexpected\":\"false\","),
                observed.replace("\"config\":{", "\"config\":{\"included.client.audience\":\"other\","),
                observed.replace("\"userinfo.token.claim\":\"false\"", "\"userinfo.token.claim\":null"),
                observed.substring(0, observed.length()-1) + ",{}]"}) {
            mapperJson = changed;
            assertEquals(KeycloakM2mAdminException.Category.CONFLICT,
                    category(() -> adapter.createDisabled(CLIENT)));
        }
        assertEquals(0, posts.get());
        assertEquals(0, puts.get());
    }

    @Test void optionalKnownMapperDefaultsAreAcceptedButBusinessScopesAreRejected() {
        exists = true;
        mapperJson = mapperJson.replace("\"config\":{", "\"config\":{\"lightweight.claim\":\"false\",");
        assertTrue(adapter.isAudienceCompliant(CLIENT));
        defaultScopes = "[\"payment.read\"]";
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT,
                category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(0, posts.get());
    }

    @Test void newClientNativeScopeIsDetached() {
        defaultScopes = "[\"service_account\"]";
        assertFalse(adapter.createDisabled(CLIENT).enabled());
        assertEquals(1, posts.get());
        assertEquals(1, deletes.get());
        assertEquals(0, puts.get());
        assertEquals("[]", defaultScopes);
    }

    @Test void alreadyCompliantCreationDoesNotDetach() {
        assertFalse(adapter.createDisabled(CLIENT).enabled());
        assertEquals(0, deletes.get());
    }

    @Test void existingNativeScopeIsNotRepaired() {
        exists = true;
        defaultScopes = "[\"service_account\"]";
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT, category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(0, posts.get());
        assertEquals(0, deletes.get());
    }

    @Test void unexpectedScopesAreNeverDetached() {
        for (String value : new String[]{"[\"payment.read\"]", "[\"unknown\"]", "[\"service_account\",\"payment.read\"]"}) {
            exists = false;
            defaultScopes = value;
            assertEquals(KeycloakM2mAdminException.Category.CONFLICT, category(() -> adapter.createDisabled(CLIENT)));
        }
        assertEquals(0, deletes.get());
    }

    @Test void invalidMapperPreventsDetachment() {
        defaultScopes = "[\"service_account\"]";
        mapperPresent = false;
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT, category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(0, deletes.get());
    }

    @Test void ambiguousScopeAssociationPreventsDetachment() {
        defaultScopes = "[\"service_account\"]";
        associationOverride = "[{\"name\":\"service_account\",\"id\":\"bad\"}]";
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT, category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(0, deletes.get());
    }

    @Test void unexpectedOptionalAssociationPreventsDetachment() {
        defaultScopes = "[\"service_account\"]";
        optionalAssociations = "[{\"name\":\"payment.read\"}]";
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT, category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(0, deletes.get());
    }

    @Test void forbiddenDetachmentFailsClosed() {
        defaultScopes = "[\"service_account\"]";
        deleteStatus = 403;
        assertEquals(KeycloakM2mAdminException.Category.FORBIDDEN, category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(1, deletes.get());
    }

    @Test void uncertainDetachmentIsNotRetried() {
        defaultScopes = "[\"service_account\"]";
        deleteStatus = 503;
        assertEquals(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME, category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(1, deletes.get());
    }

    @Test void retainedScopeAfterDeleteFailsClosed() {
        defaultScopes = "[\"service_account\"]";
        persistDelete = false;
        assertEquals(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME, category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(1, deletes.get());
    }

    @Test void uncertainCreationDoesNotDetach() {
        createStatus = 503;
        defaultScopes = "[\"service_account\"]";
        assertEquals(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME, category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(1, posts.get());
        assertEquals(0, deletes.get());
    }

    @Test void conflictCreationDoesNotDetach() {
        createStatus = 409;
        defaultScopes = "[\"service_account\"]";
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT, category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(0, deletes.get());
    }
}
