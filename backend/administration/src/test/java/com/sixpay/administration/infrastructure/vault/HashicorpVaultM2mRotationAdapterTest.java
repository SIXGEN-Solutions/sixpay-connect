package com.sixpay.administration.infrastructure.vault;

import com.sixpay.administration.application.port.output.M2mRotationVaultPort;
import com.sixpay.administration.application.port.output.KeycloakM2mSecretRotationPort.SecretValue;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class HashicorpVaultM2mRotationAdapterTest {
    private HttpServer server;
    private final AtomicInteger writes = new AtomicInteger();
    private volatile int version = 1;
    private volatile String current = "old-test-secret";
    private volatile String pending = "";
    private volatile String correlation = "";
    private volatile boolean adopted;
    private volatile boolean deny;
    private volatile boolean timeoutAfterWrite;
    private volatile boolean staleOnNextWrite;

    private HashicorpVaultM2mRotationAdapter adapter() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/", this::handle);
        server.start();
        return new HashicorpVaultM2mRotationAdapter(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                "secret", "sixpay/m2m", "local-role", "local-secret");
    }

    @AfterEach void close() {
        if (server != null) server.stop(0);
    }

    @Test void stageAdoptionAndAtomicPromotion() throws Exception {
        var vault = adapter();
        vault.requireReady("machine-1", "P1");
        assertEquals("old-test-secret", vault.current("machine-1", "P1").value());
        vault.stage("machine-1", "P1", new SecretValue("new-test-secret"), "corr");
        assertEquals("new-test-secret", vault.pending("machine-1", "P1", "corr").value());
        assertEquals("old-test-secret", vault.current("machine-1", "P1").value());
        assertThrows(IllegalStateException.class, () -> vault.requireAdopted("machine-1", "P1", "corr"));
        assertThrows(IllegalStateException.class, () -> vault.promote("machine-1", "P1", "corr"));
        assertEquals(1, writes.get());
        adopted = true; // External admin attestation, NEVER created by the adapter.
        vault.requireAdopted("machine-1", "P1", "corr");
        vault.promote("machine-1", "P1", "corr");
        assertEquals(2, writes.get());
        assertEquals("new-test-secret", vault.current("machine-1", "P1").value());
        assertThrows(IllegalStateException.class, () -> vault.pending("machine-1", "P1", "corr"));
    }

    @Test void denyFailsClosedBeforeMutation() throws Exception {
        var vault = adapter();
        deny = true;
        assertThrows(IllegalStateException.class, () -> vault.requireReady("machine-1", "P1"));
        assertThrows(IllegalStateException.class, () -> vault.stage(
                "machine-1", "P1", new SecretValue("new"), "corr"));
        assertEquals(0, writes.get());
    }

    @Test void concurrentCasDoesNotClobberCurrentVersion() throws Exception {
        var vault = adapter();
        vault.stage("machine-1", "P1", new SecretValue("new-test-secret"), "corr");
        assertThrows(IllegalStateException.class, () -> vault.stage(
                "machine-1", "P1", new SecretValue("other"), "corr2"));
        assertEquals(1, writes.get());
    }

    @Test void staleCasFailsClosedWithoutOverwrite() throws Exception {
        var vault = adapter();
        staleOnNextWrite = true;
        assertThrows(IllegalStateException.class, () -> vault.stage(
                "machine-1", "P1", new SecretValue("new-test-secret"), "corr"));
        assertEquals(0, writes.get());
        assertEquals("old-test-secret", vault.current("machine-1", "P1").value());
    }

    @Test void responseLostAfterWriteIsNotRetried() throws Exception {
        var vault = adapter();
        timeoutAfterWrite = true;
        assertThrows(IllegalStateException.class, () -> vault.stage(
                "machine-1", "P1", new SecretValue("new-test-secret"), "corr"));
        assertEquals(1, writes.get());
    }

    @Test void rejectsUnsafeConfiguration() {
        assertThrows(IllegalStateException.class, () -> new HashicorpVaultM2mRotationAdapter(
                URI.create("http://external.example:8200"), "secret", "sixpay/m2m", "role", "secret"));
        assertThrows(IllegalStateException.class, () -> new HashicorpVaultM2mRotationAdapter(
                URI.create("https://vault.example:8200"), "../secret", "sixpay/m2m", "role", "secret"));
    }

    @Test void disabledFeatureDoesNotCreateVaultBeanWithoutVault() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                    "sixpay.administration.m2m-rotation.enabled", "false")));
            context.register(HashicorpVaultM2mRotationConfiguration.class);
            context.refresh();
            assertTrue(context.getBeansOfType(M2mRotationVaultPort.class).isEmpty());
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            if (deny) { reply(exchange, 403, "{}"); return; }
            if (path.equals("/v1/auth/approle/login")) {
                reply(exchange, 200, "{\"auth\":{\"client_token\":\"vault-test-token\"}}");
                return;
            }
            if (!"vault-test-token".equals(exchange.getRequestHeaders().getFirst("X-Vault-Token"))) {
                reply(exchange, 403, "{}"); return;
            }
            if (path.contains("/adoptions/")) {
                if (!adopted) { reply(exchange, 404, "{}"); return; }
                reply(exchange, 200, "{\"data\":{\"data\":{\"adopted\":true,\"client_id\":\"machine-1\","
                        + "\"partner_identifier\":\"P1\",\"correlation_id\":\"corr\",\"adopted_by\":\"local-admin\"}}}");
                return;
            }
            if (!path.contains("/credentials/")) { reply(exchange, 404, "{}"); return; }
            if ("GET".equals(exchange.getRequestMethod())) {
                reply(exchange, 200, "{\"data\":{\"metadata\":{\"version\":" + version + "},\"data\":{"
                        + "\"client_id\":\"machine-1\",\"partner_identifier\":\"P1\","
                        + "\"current_secret\":\"" + current + "\",\"pending_secret\":\"" + pending + "\","
                        + "\"pending_correlation_id\":\"" + correlation + "\"}}}");
                return;
            }
            if ("POST".equals(exchange.getRequestMethod())) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (staleOnNextWrite) { staleOnNextWrite = false; version++; }
                if (!body.contains("\"cas\":" + version)) { reply(exchange, 400, "{}"); return; }
                // Deterministic mock input: fixture values only, not a production JSON parser.
                if (body.contains("\"pending_secret\":\"new-test-secret\"")) {
                    pending = "new-test-secret";
                    correlation = "corr";
                } else if (body.contains("\"current_secret\":\"new-test-secret\"")) {
                    current = "new-test-secret";
                    pending = "";
                    correlation = "";
                } else { reply(exchange, 400, "{}"); return; }
                version++;
                writes.incrementAndGet();
                if (timeoutAfterWrite) { exchange.close(); return; }
                reply(exchange, 200, "{\"data\":{\"version\":" + version + "}}");
                return;
            }
            reply(exchange, 405, "{}");
        }
    }

    private static void reply(HttpExchange exchange, int status, String payload) throws IOException {
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var stream = exchange.getResponseBody()) { stream.write(bytes); }
    }
}
