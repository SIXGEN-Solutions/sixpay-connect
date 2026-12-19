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

/** Controlled HTTP fault injection; NOT a real Keycloak interoperability claim. */
class KeycloakM2mActivationHttpTest {
    private static final String CLIENT = "prov4b2-machine";
    private static final String UUID = "01234567-89ab-cdef-0123-456789abcdef";
    HttpServer server;
    KeycloakM2mClientAdministrationAdapter adapter;
    AtomicInteger puts = new AtomicInteger();
    volatile boolean managed = true, enabled = false;
    volatile boolean fullScope = false;
    volatile boolean mapperPresent = true;
    private volatile String mapperJson = "[{\"id\":\"84429eac-f5c1-446c-ab02-eda09399237a\",\"name\":\"sixpay-api-audience\",\"protocol\":\"openid-connect\",\"protocolMapper\":\"oidc-audience-mapper\",\"consentRequired\":false,\"config\":{\"id.token.claim\":\"false\",\"access.token.claim\":\"true\",\"introspection.token.claim\":\"true\",\"included.custom.audience\":\"sixpay-api\",\"userinfo.token.claim\":\"false\"}}]";
    private volatile String authorizationField = "";
    private volatile String defaultScopes = "[]";
    volatile int putStatus = 204;
    volatile boolean persistBeforeError = false;

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/realms/test/protocol/openid-connect/token",
                e -> reply(e, 200, "{\"access_token\":\"test-token\"}"));
        server.createContext("/admin/realms/test/clients", this::clients);
        server.start();
        adapter = new KeycloakM2mClientAdministrationAdapter(new KeycloakM2mAdminSettings(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                "test", "admin-client", "test-only-secret"));
    }
    @AfterEach void stop() { if (server != null) server.stop(0); }

    private void clients(HttpExchange e) throws IOException {
        String uri = e.getRequestURI().toString();
        if ("GET".equals(e.getRequestMethod()) && uri.endsWith("/protocol-mappers/models")) {
            reply(e, 200, mapperPresent ? mapperJson : "[]");
        } else if ("GET".equals(e.getRequestMethod()) && uri.endsWith("/default-client-scopes")) {
            reply(e, 200, "[]");
        } else if ("GET".equals(e.getRequestMethod()) && uri.endsWith("/optional-client-scopes")) {
            reply(e, 200, "[]");
        } else if ("GET".equals(e.getRequestMethod())) {
            if (uri.contains("clientId=" + CLIENT)) reply(e, 200, "[" + clientJson() + "]");
            else reply(e, 200, "[]");
        } else if ("PUT".equals(e.getRequestMethod()) && uri.endsWith("/" + UUID)) {
            puts.incrementAndGet();
            String body = new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (body.contains("\"enabled\":true") && (putStatus == 204 || persistBeforeError)) enabled = true;
            reply(e, putStatus, "");
        } else reply(e, 404, "");
    }
    private String clientJson() {
        return "{\"id\":\"" + UUID + "\",\"clientId\":\"" + CLIENT + "\","
                + "\"enabled\":" + enabled + ",\"fullScopeAllowed\":" + fullScope + ","
                + "\"protocol\":\"openid-connect\",\"publicClient\":false,\"serviceAccountsEnabled\":true,\"standardFlowEnabled\":false,\"implicitFlowEnabled\":false,\"directAccessGrantsEnabled\":false," + authorizationField + "\"defaultClientScopes\":" + defaultScopes + ",\"optionalClientScopes\":[],"
                + "\"attributes\":{\"" + (managed ? "sixpay.prov2.managed" : "unmanaged")
                + "\":\"true\"}}";
    }
    private static void reply(HttpExchange exchange, int code, String text) throws IOException {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        try {
            if (body.length == 0) exchange.sendResponseHeaders(code, -1);
            else {
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(code, body.length);
                exchange.getResponseBody().write(body);
            }
        } finally { exchange.close(); }
    }
    private KeycloakM2mAdminException.Category failureCategory() {
        return assertThrows(KeycloakM2mAdminException.class, () -> adapter.enable(CLIENT)).category();
    }
    @Test void enablesExactOwnedClientWithNoGrantedScopes() {
        assertTrue(adapter.enable(CLIENT).enabled());
        assertEquals(1, puts.get());
        assertTrue(enabled);
    }
    @Test void strictEmptyProjectionEnablesDisabledClient() {
        assertTrue(adapter.enable(CLIENT, java.util.Set.of()).enabled());
        assertEquals(1, puts.get());
    }
    @Test void strictEmptyProjectionRejectsAlreadyEnabledClient() {
        enabled = true;
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT,
                assertThrows(KeycloakM2mAdminException.class,
                        () -> adapter.enable(CLIENT, java.util.Set.of())).category());
        assertEquals(0, puts.get());
    }
    @Test void strictActivationTimeoutNeverRetries() {
        putStatus = 503;
        persistBeforeError = true;
        assertEquals(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME,
                assertThrows(KeycloakM2mAdminException.class,
                        () -> adapter.enable(CLIENT, java.util.Set.of())).category());
        assertEquals(1, puts.get());
    }
    @Test void missingAudienceCannotBeEnabled() {
        mapperPresent = false;
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT, failureCategory());
        assertEquals(0, puts.get());
    }
    @Test void unmanagedClientCannotBeEnabled() {
        managed = false;
        assertEquals(KeycloakM2mAdminException.Category.FORBIDDEN, failureCategory());
        assertEquals(0, puts.get());
    }
    @Test void inheritedFullScopeCannotBeEnabled() {
        fullScope = true;
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT, failureCategory());
        assertEquals(0, puts.get());
    }
    @Test void provider403NeverClaimsSuccess() {
        putStatus = 403;
        assertEquals(KeycloakM2mAdminException.Category.FORBIDDEN, failureCategory());
        assertEquals(1, puts.get());
    }
    @Test void provider503AfterWriteStillYieldsUnknownNotSuccess() {
        putStatus = 503;
        persistBeforeError = true;
        assertEquals(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME, failureCategory());
        assertEquals(1, puts.get());
        assertTrue(enabled); // Provider-side success must not override unknown transport result.
    }
    @Test void provider503WithoutWriteYieldsUnknownWithoutRetry() {
        putStatus = 503;
        assertEquals(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME, failureCategory());
        assertEquals(1, puts.get());
        assertFalse(enabled);
    }

    @Test void authorizationServicesEnabledPreventsActivation() {
        authorizationField = "\"authorizationServicesEnabled\":true,";
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT, failureCategory());
        assertEquals(0, puts.get());
    }

    @Test void unexpectedMapperPropertyPreventsActivation() {
        mapperJson = mapperJson.replace("\"config\":{", "\"config\":{\"unexpected\":\"false\",");
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT, failureCategory());
        assertEquals(0, puts.get());
    }

    @Test void userInfoClaimPreventsActivation() {
        mapperJson = mapperJson.replace("\"userinfo.token.claim\":\"false\"", "\"userinfo.token.claim\":\"true\"");
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT, failureCategory());
        assertEquals(0, puts.get());
    }
}
