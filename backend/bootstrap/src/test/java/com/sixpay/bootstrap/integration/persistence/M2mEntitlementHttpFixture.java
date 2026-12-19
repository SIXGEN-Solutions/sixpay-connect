package com.sixpay.bootstrap.integration.persistence;

import com.sixpay.administration.infrastructure.keycloak.KeycloakM2mClientAdministrationAdapter;
import com.sixpay.administration.infrastructure.keycloak.KeycloakM2mAdminSettings;

import com.sixpay.security.authorization.M2mEntitlementCatalog;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

final class M2mEntitlementHttpFixture implements AutoCloseable {
    private final String clientId;
    private static final String UUID = "01234567-89ab-cdef-0123-456789abcdef";
    private static final String ROOT = "/admin/realms/sandbox";
    private final Map<String,String> catalog = new LinkedHashMap<>();
    final Set<String> assigned = new java.util.concurrent.ConcurrentSkipListSet<>();
    final List<String> writes = new java.util.concurrent.CopyOnWriteArrayList<>();
    private HttpServer server;
    final KeycloakM2mClientAdministrationAdapter adapter;
    private final boolean managed = true, mapperValid = true, hidden = false;
    volatile int mutationStatus = 204;
    M2mEntitlementHttpFixture(String clientId) throws Exception {
        this.clientId = clientId;
        var scopes = M2mEntitlementCatalog.values();
        for (int i = 0; i < scopes.size(); i++) catalog.put(scopes.get(i), "scope-00000000000" + i);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/realms/sandbox/protocol/openid-connect/token", e -> reply(e, 200, "{\"access_token\":\"fixture-token\"}"));
        server.createContext(ROOT, this::handle);
        server.start();
        adapter = new KeycloakM2mClientAdministrationAdapter(new KeycloakM2mAdminSettings(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "sandbox", "admin", "fixture-secret"));
    }
    @Override public void close() { server.stop(0); }
    private String scopeJson(String name) {
        return "{\"name\":\"" + name + "\",\"id\":\"" + catalog.get(name) + "\",\"protocol\":\"openid-connect\",\"attributes\":{\"include.in.token.scope\":\"true\"},\"protocolMappers\":[]}";
    }
    private String array(Collection<String> names) { return names.stream().map(this::scopeJson).collect(Collectors.joining(",", "[", "]")); }
    private void handle(HttpExchange e) throws java.io.IOException {
        String path = e.getRequestURI().getPath();
        String method = e.getRequestMethod();
        if (!"Bearer fixture-token".equals(e.getRequestHeaders().getFirst("Authorization"))) { reply(e, 401, ""); return; }
        if (method.equals("GET")) {
            if (path.equals(ROOT + "/client-scopes")) { reply(e, 200, array(catalog.keySet())); return; }
            if (path.equals(ROOT + "/clients")) {
                if (e.getRequestURI().getRawQuery() == null || !Set.of(e.getRequestURI().getRawQuery().split("&")).equals(Set.of("clientId=" + clientId, "search=false"))) { reply(e, 200, "[]"); return; }
                String names = assigned.stream().map(n -> "\"" + n + "\"").collect(Collectors.joining(",", "[", "]"));
                reply(e, 200, "[{\"id\":\"" + UUID + "\",\"clientId\":\"" + clientId + "\",\"enabled\":true,\"protocol\":\"openid-connect\",\"publicClient\":false,\"serviceAccountsEnabled\":true,\"fullScopeAllowed\":false,\"standardFlowEnabled\":false,\"implicitFlowEnabled\":false,\"directAccessGrantsEnabled\":false,\"defaultClientScopes\":[],\"optionalClientScopes\":" + names + ",\"attributes\":{\"sixpay.prov2.managed\":\"" + managed + "\"}}]"); return;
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
}
