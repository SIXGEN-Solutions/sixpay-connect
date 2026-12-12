package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort.Check;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.Target;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.Confinement;
import com.sixpay.administration.infrastructure.keycloak.IndependentKeycloakCorroborationAdapter.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

/** Synthetic trust/retention doubles exercise HTTP observation only, not lab qualification. */
class IndependentKeycloakCorroborationAdapterTest {
    private static final UUID TARGET = UUID.fromString("12345678-1234-1234-1234-123456789abc");
    private static final UUID ADMIN = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID VERIFIER = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID REFERENCE = UUID.randomUUID();
    private HttpServer server;
    private URI origin;
    private volatile String targetBody = "[]";
    private volatile String directBody = representation("fixture", TARGET, false);
    private volatile int targetStatus = 200;
    private UUID historical = TARGET;
    private boolean qualified = true;
    private boolean valid = true;
    private boolean store = true;
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicInteger forbiddenRequests = new AtomicInteger();
    private final AtomicReference<Observation> retained = new AtomicReference<>();

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        origin = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        server.createContext("/", e -> {
            requests.incrementAndGet();
            String path = e.getRequestURI().getPath();
            String query = e.getRequestURI().getRawQuery();
            String root = "/admin/realms/test/clients";
            String body = "{}";
            int status = 403;
            if (path.equals("/realms/test/protocol/openid-connect/token") && e.getRequestMethod().equals("POST")) {
                String form = new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (form.equals("grant_type=client_credentials&client_id=verifier&client_secret=synthetic")) {
                    body = "{\"access_token\":\"test-token\"}"; status = 200;
                }
            } else if (e.getRequestMethod().equals("GET") && "Bearer test-token".equals(e.getRequestHeaders().getFirst("Authorization"))) {
                if (path.equals(root) && "clientId=verifier&search=false".equals(query)) {
                    body = "[" + representation("verifier", VERIFIER, true) + "]"; status = 200;
                } else if (path.equals(root) && "clientId=admin&search=false".equals(query)) {
                    body = "[" + representation("admin", ADMIN, true) + "]"; status = 200;
                } else if (path.equals(root) && "clientId=fixture&search=false".equals(query)) {
                    body = targetBody; status = targetStatus;
                } else if (path.equals(root + "/" + TARGET) && query == null) {
                    body = directBody; status = 200;
                } else forbiddenRequests.incrementAndGet();
            } else forbiddenRequests.incrementAndGet();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            e.getResponseHeaders().set("Content-Type", "application/json");
            e.sendResponseHeaders(status, bytes.length);
            try (var output = e.getResponseBody()) { output.write(bytes); }
            finally { e.close(); }
        });
        server.start();
    }
    @AfterEach void stop() { if (server != null) server.stop(0); assertEquals(0, forbiddenRequests.get()); }
    private static String representation(String name, UUID id, boolean enabled) {
        return "{\"clientId\":\"" + name + "\",\"id\":\"" + id + "\",\"enabled\":" + enabled
                + ",\"attributes\":{\"sixpay.prov2.managed\":\"true\"}}";
    }
    private Check check() {
        return new Check(new Target("fixture", "P", "C", UUID.randomUUID(), 3), origin,
                "test", "admin", UUID.randomUUID(), Instant.now());
    }
    private IndependentKeycloakCorroborationAdapter adapter() {
        return new IndependentKeycloakCorroborationAdapter(new KeycloakM2mAdminSettings(origin, "test", "verifier", "synthetic"),
                "admin", new TrustSource() {
                    public Optional<Qualification> qualify(Check c, String v) {
                        return qualified ? Optional.of(new Qualification(c, v, UUID.randomUUID(), UUID.randomUUID(), historical)) : Optional.empty();
                    }
                    public boolean stillValid(Check c, Qualification q) { return valid; }
                }, observation -> {
                    if (!store) return Optional.empty();
                    retained.set(observation); return Optional.of(REFERENCE);
                });
    }
    @Test void absentWithQualifiedContextIsRetained() {
        Check c = check(); var proof = adapter().verify(c).orElseThrow();
        assertEquals(Confinement.ABSENT, proof.confinement()); assertNull(proof.providerClientId());
        assertEquals(REFERENCE, proof.evidenceReference()); assertEquals(c, retained.get().check());
        assertEquals(4, requests.get());
    }
    @Test void disabledWithHistoricalUuidAndDirectRead() {
        targetBody = "[" + directBody + "]";
        var proof = adapter().verify(check()).orElseThrow();
        assertEquals(Confinement.DISABLED, proof.confinement()); assertEquals(TARGET, proof.providerClientId());
        assertEquals(5, requests.get());
    }
    @Test void missingTrustRefusesBeforeNetwork() {
        qualified = false; assertTrue(adapter().verify(check()).isEmpty()); assertEquals(0, requests.get());
    }
    @Test void exclusionLostRefuses() {
        valid = false; assertTrue(adapter().verify(check()).isEmpty()); assertEquals(0, requests.get());
    }
    @Test void absentHistoryOrRecreatedUuidRefuses() {
        targetBody = "[" + directBody + "]";
        historical = null; assertTrue(adapter().verify(check()).isEmpty());
        historical = UUID.randomUUID(); assertTrue(adapter().verify(check()).isEmpty()); assertNull(retained.get());
    }
    @Test void contradictoryDirectReadRefuses() {
        targetBody = "[" + directBody + "]"; directBody = representation("fixture", TARGET, true);
        assertTrue(adapter().verify(check()).isEmpty()); assertNull(retained.get());
    }
    @Test void malformedAndAmbiguousRefuse() {
        for (String body : new String[]{"null", "{}", "[] {}", "[null]", "[{},{}]", "[" + directBody.replace("false", "\"false\"") + "]"}) {
            targetBody = body; assertTrue(adapter().verify(check()).isEmpty());
        }
        assertNull(retained.get());
    }
    @Test void providerErrorsNotRetried() {
        for (int status : new int[]{401,403,404,429,500,503}) {
            targetStatus = status; requests.set(0);
            assertTrue(adapter().verify(check()).isEmpty()); assertEquals(4, requests.get());
        }
    }
    @Test void staleAndWrongRealmRefuseBeforeNetwork() {
        Check c = check();
        assertTrue(adapter().verify(new Check(c.target(), origin, "other", "admin", c.executionId(), c.requestedAt())).isEmpty());
        assertTrue(adapter().verify(new Check(c.target(), origin, "test", "admin", c.executionId(), Instant.now().minusSeconds(61))).isEmpty());
        assertEquals(0, requests.get());
    }
    @Test void retentionFailureRefuses() {
        store = false; assertTrue(adapter().verify(check()).isEmpty()); assertNull(retained.get());
    }
}
