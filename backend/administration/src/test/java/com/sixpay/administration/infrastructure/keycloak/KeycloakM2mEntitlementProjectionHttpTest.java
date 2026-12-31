package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.port.output.KeycloakM2mEntitlementProjectionPort.*;
import com.sixpay.security.authorization.M2mEntitlementCatalog;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.*;

class KeycloakM2mEntitlementProjectionHttpTest {
    private static final String UUID = "01234567-89ab-cdef-0123-456789abcdef";
    private static final String ROOT = "/admin/realms/sandbox";
    private final Map<String,String> catalog = new LinkedHashMap<>();
    private final Set<String> assigned = new TreeSet<>();
    private final List<String> writes = new ArrayList<>();
    private HttpServer server;
    private KeycloakM2mClientAdministrationAdapter adapter;
    private boolean managed = true, mapperValid = true, hidden = false;
    private int mutationStatus = 204;
    @BeforeEach void setup() throws Exception {
        var scopes = M2mEntitlementCatalog.values();
        for (int i = 0; i < scopes.size(); i++) catalog.put(scopes.get(i), "scope-00000000000" + i);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/realms/sandbox/protocol/openid-connect/token", e -> reply(e, 200, "{\"access_token\":\"fixture-token\"}"));
        server.createContext(ROOT, this::handle);
        server.start();
        adapter = new KeycloakM2mClientAdministrationAdapter(new KeycloakM2mAdminSettings(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "sandbox", "admin", "fixture-secret"));
    }
    @AfterEach void close() { server.stop(0); }
    private String scopeJson(String name) {
        return "{\"name\":\"" + name + "\",\"id\":\"" + catalog.get(name) + "\",\"protocol\":\"openid-connect\",\"attributes\":{\"include.in.token.scope\":\"true\"},\"protocolMappers\":[]}";
    }
    private String array(Collection<String> names) { return names.stream().map(this::scopeJson).collect(Collectors.joining(",", "[", "]")); }
    private void handle(HttpExchange e) throws java.io.IOException {
        String path = e.getRequestURI().getPath();
        String method = e.getRequestMethod();
        if (method.equals("GET")) {
            if (path.equals(ROOT + "/client-scopes")) { reply(e, 200, array(catalog.keySet())); return; }
            if (path.equals(ROOT + "/clients")) {
                String names = assigned.stream().map(n -> "\"" + n + "\"").collect(Collectors.joining(",", "[", "]"));
                reply(e, 200, "[{\"id\":\"" + UUID + "\",\"clientId\":\"client\",\"enabled\":true,\"protocol\":\"openid-connect\",\"publicClient\":false,\"serviceAccountsEnabled\":true,\"fullScopeAllowed\":false,\"standardFlowEnabled\":false,\"implicitFlowEnabled\":false,\"directAccessGrantsEnabled\":false,\"defaultClientScopes\":[],\"optionalClientScopes\":" + names + ",\"attributes\":{\"sixpay.prov2.managed\":\"" + managed + "\"}}]"); return;
            }
            if (path.endsWith("/protocol-mappers/models")) { reply(e, 200, mapperValid ? "[{\"name\":\"sixpay-api-audience\",\"protocol\":\"openid-connect\",\"protocolMapper\":\"oidc-audience-mapper\",\"config\":{\"included.custom.audience\":\"sixpay-api\",\"access.token.claim\":\"true\",\"id.token.claim\":\"false\"}}]" : "[]"); return; }
            if (path.endsWith("/default-client-scopes")) { reply(e, 200, "[]"); return; }
            if (path.endsWith("/optional-client-scopes")) { reply(e, 200, hidden ? "[]" : array(assigned)); return; }
        }
        if (path.startsWith(ROOT + "/clients/" + UUID + "/optional-client-scopes/") && (method.equals("PUT") || method.equals("DELETE"))) {
            String id = path.substring(path.lastIndexOf('/')+1);
            String name = catalog.entrySet().stream().filter(v -> v.getValue().equals(id)).map(Map.Entry::getKey).findFirst().orElseThrow();
            writes.add(method + " " + name);
            if (mutationStatus == 204 || mutationStatus == 503) { if (method.equals("PUT")) assigned.add(name); else assigned.remove(name); }
            reply(e, mutationStatus, ""); return;
        }
        reply(e, 404, "");
    }
    private static void reply(HttpExchange e, int status, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        try { if (bytes.length == 0) e.sendResponseHeaders(status, -1); else { e.getResponseHeaders().set("Content-Type", "application/json"); e.sendResponseHeaders(status, bytes.length); e.getResponseBody().write(bytes); } }
        finally { e.close(); }
    }
    @Test void strictNonEmptyProjectionRejectsAlreadyEnabledClient() {
        assigned.add("payment.read");
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT,
                assertThrows(KeycloakM2mAdminException.class,
                        () -> adapter.enable("client", Set.of("payment.read"))).category());
        assertTrue(writes.isEmpty());
    }
    @Test void exactProjectionReadRejectsUnexpectedScopesHiddenAssociationsAndUnmanagedClient() {
        assigned.add("payment.read");
        assertTrue(adapter.isProjectionCompliant("client",true,Set.of("payment.read")));
        assertFalse(adapter.isProjectionCompliant("client",true,Set.of("payment.initiate")));
        assertFalse(adapter.isProjectionCompliant("client",false,Set.of("payment.read")));
        hidden = true;
        assertFalse(adapter.isProjectionCompliant("client",true,Set.of("payment.read")));
        hidden = false; managed = false;
        assertFalse(adapter.isProjectionCompliant("client",true,Set.of("payment.read")));
        assertTrue(writes.isEmpty());
    }
    @Test void removesBeforeAddingAndPreservesLegacyEmptyScopeCheck() {
        assigned.add("payment.initiate");
        assertEquals(Set.of("payment.read"), adapter.replace("client", Set.of("payment.initiate"), Set.of("payment.read")));
        assertEquals(List.of("DELETE payment.initiate", "PUT payment.read"), writes);
        assertFalse(adapter.isAudienceCompliant("client"));
    }
    @Test void refusesUnmanagedClientAndMissingMapper() {
        managed = false;
        assertThrows(ProjectionException.class, () -> adapter.replace("client", Set.of(), Set.of("payment.read")));
        managed = true; mapperValid = false;
        assertThrows(ProjectionException.class, () -> adapter.replace("client", Set.of(), Set.of("payment.read")));
        assertTrue(writes.isEmpty());
    }
    @Test void rejectsPreexistingDriftAndIncompleteCatalogue() {
        assigned.add("payment.initiate");
        assertEquals(Failure.DRIFT, assertThrows(ProjectionException.class, () -> adapter.replace("client", Set.of(), Set.of("payment.read"))).failure());
        assigned.clear(); catalog.remove("payment.initiate");
        assertThrows(ProjectionException.class, () -> adapter.replace("client", Set.of(), Set.of("payment.read")));
        assertTrue(writes.isEmpty());
    }
    @Test void uncertainWriteNeverRetriesOrAddsAnotherScope() {
        mutationStatus = 503;
        assertEquals(Failure.UNKNOWN, assertThrows(ProjectionException.class, () -> adapter.replace("client", Set.of(), Set.of("payment.read", "payment.initiate"))).failure());
        assertEquals(1, writes.size());
    }
    @Test void hiddenAssociationsAndForbiddenMutationFailClosed() {
        assigned.add("payment.read"); hidden = true;
        assertThrows(ProjectionException.class, () -> adapter.replace("client", Set.of("payment.read"), Set.of()));
        assertTrue(writes.isEmpty());
        hidden = false; mutationStatus = 403;
        assertEquals(Failure.UNKNOWN, assertThrows(ProjectionException.class, () -> adapter.replace("client", Set.of("payment.read"), Set.of())).failure());
        assertEquals(1, writes.size());
    }
    @Test void rejectsAdminAndUnknownScopeWithoutWrites() {
        assertThrows(ProjectionException.class, () -> adapter.replace("admin", Set.of(), Set.of("payment.read")));
        assertThrows(IllegalArgumentException.class, () -> adapter.replace("client", Set.of(), Set.of("unknown")));
        assertTrue(writes.isEmpty());
    }
}
