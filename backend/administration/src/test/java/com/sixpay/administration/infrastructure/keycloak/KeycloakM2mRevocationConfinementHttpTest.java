package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort;
import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort.Check;
import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort.Corroboration;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.*;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/** Loopback HTTP doubles: no real IAM credential, provider or database. */
class KeycloakM2mRevocationConfinementHttpTest {
    private static final String CLIENT = "test-machine-1";
    private static final String ADMIN = "sandbox-admin";
    private static final String ROOT = "/admin/realms/sandbox/clients";
    private static final String TOKEN_PATH = "/realms/sandbox/protocol/openid-connect/token";
    private static final UUID ID = UUID.fromString("01234567-89ab-cdef-0123-456789abcdef");
    private static final UUID ADMIN_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID OTHER = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
    private static final UUID REFERENCE = UUID.fromString("99999999-8888-7777-6666-555555555555");
    private final Target target = new Target(CLIENT, "PARTNER-IT", "historical-correlation", UUID.randomUUID(), 3);
    private final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    private HttpServer server;
    private KeycloakM2mClientAdministrationAdapter existing;
    private volatile int targetStatus;
    private volatile int tokenStatus;
    private volatile int directStatus;
    private volatile String tokenBody;
    private volatile String adminBody;
    private volatile String targetBody;
    private volatile String directBody;
    private volatile String targetContentType;

    @BeforeEach void start() throws Exception {
        targetStatus = tokenStatus = directStatus = 200;
        targetContentType = "application/json";
        tokenBody = "{\"access_token\":\"synthetic-token\"}";
        adminBody = "[{\"clientId\":\"" + ADMIN + "\",\"id\":\"" + ADMIN_ID + "\",\"enabled\":true}]";
        targetBody = "[]";
        directBody = disabled(ID);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::serve);
        server.start();
        existing = new KeycloakM2mClientAdministrationAdapter(new KeycloakM2mAdminSettings(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                "sandbox", ADMIN, "synthetic-test-secret"));
    }

    @AfterEach void stop() {
        if (server != null) server.stop(0);
        // Only the approved token POST and approved GET paths are permitted.
        assertTrue(calls.stream().allMatch(call -> call.equals("POST " + TOKEN_PATH)
                || call.equals("GET " + ROOT + "?clientId=" + ADMIN + "&search=false")
                || call.equals("GET " + ROOT + "?clientId=" + CLIENT + "&search=false")
                || call.equals("GET " + ROOT + "/" + ID)), "Unexpected provider request");
    }

    private void serve(HttpExchange e) throws IOException {
        String path = e.getRequestURI().getPath();
        String query = e.getRequestURI().getRawQuery();
        String method = e.getRequestMethod();
        calls.add(method + " " + path + (query == null ? "" : "?" + query));
        if (path.equals(TOKEN_PATH) && method.equals("POST")) {
            e.getRequestBody().readAllBytes();
            reply(e, tokenStatus, tokenBody, "application/json");
        } else if (method.equals("GET") && "Bearer synthetic-token".equals(e.getRequestHeaders().getFirst("Authorization"))) {
            if (path.equals(ROOT) && ("clientId=" + ADMIN + "&search=false").equals(query)) {
                reply(e, 200, adminBody, "application/json");
            } else if (path.equals(ROOT) && ("clientId=" + CLIENT + "&search=false").equals(query)) {
                reply(e, targetStatus, targetBody, targetContentType);
            } else if (path.equals(ROOT + "/" + ID) && query == null) {
                reply(e, directStatus, directBody, "application/json");
            } else reply(e, 404, "{}", "application/json");
        } else reply(e, 403, "{}", "application/json");
    }

    private static void reply(HttpExchange e, int status, String value, String contentType) throws IOException {
        try {
            if (contentType != null) e.getResponseHeaders().set("Content-Type", contentType);
            if (status == 302) e.getResponseHeaders().set("Location", "/must-not-follow");
            if (value == null || status == 204) e.sendResponseHeaders(status, -1);
            else {
                byte[] body = value.getBytes(StandardCharsets.UTF_8);
                e.sendResponseHeaders(status, body.length);
                e.getResponseBody().write(body);
            }
        } finally { e.close(); }
    }

    private static String disabled(UUID id) {
        return "{\"clientId\":\"" + CLIENT + "\",\"id\":\"" + id + "\",\"enabled\":false,"
                + "\"attributes\":{\"sixpay.prov2.managed\":\"true\"}}";
    }

    private KeycloakM2mRevocationConfinementPort port(IndependentKeycloakVisibilityPort source) {
        return existing.revocationConfinement(source);
    }

    private static Corroboration observation(Check check, Confinement state, UUID current, UUID historic) {
        return new Corroboration(check, REFERENCE, Instant.now(), state, current, historic);
    }

    private KeycloakM2mRevocationConfinementPort absent() {
        return port(check -> Optional.of(observation(check, Confinement.ABSENT, null, null)));
    }

    private KeycloakM2mRevocationConfinementPort disabled() {
        return port(check -> Optional.of(observation(check, Confinement.DISABLED, ID, ID)));
    }

    private void refuse(Failure expected, KeycloakM2mRevocationConfinementPort proof) {
        ProofException ex = assertThrows(ProofException.class, () -> proof.prove(target));
        assertEquals(expected, ex.failure());
        assertNull(ex.getCause());
        assertFalse(ex.getMessage().contains("synthetic"));
    }

    @Test void noIndependentSourceMeansNoProviderRequest() {
        refuse(Failure.INDEPENDENT_EVIDENCE_UNAVAILABLE, port(check -> Optional.empty()));
        assertTrue(calls.isEmpty());
    }

    @Test void sourceFailureIsSanitizedAndNoProviderRequestOccurs() {
        refuse(Failure.INDEPENDENT_EVIDENCE_UNAVAILABLE,
                port(check -> { throw new IllegalStateException("synthetic-private-body"); }));
        assertTrue(calls.isEmpty());
    }

    @Test void validatesTargetAndNeverLooksUpAdminAsTarget() {
        var p = absent();
        for (Target bad : List.of(new Target(ADMIN, "P", "C", UUID.randomUUID(), 1),
                new Target("invalid/target", "P", "C", UUID.randomUUID(), 1),
                new Target(CLIENT, "", "C", UUID.randomUUID(), 1),
                new Target(CLIENT, "P", " C ", UUID.randomUUID(), 1),
                new Target(CLIENT, "P", "C", null, 1),
                new Target(CLIENT, "P", "C", UUID.randomUUID(), 0),
                new Target(CLIENT, "P", "C", UUID.randomUUID(), Long.MAX_VALUE))) {
            assertEquals(Failure.INVALID_TARGET, assertThrows(ProofException.class, () -> p.prove(bad)).failure());
        }
        assertTrue(calls.isEmpty());
    }

    @Test void independentlyCorroboratedEmptyLookupIsAbsent() {
        var result = absent().prove(target);
        assertEquals(Confinement.ABSENT, result.confinement());
        assertEquals(target, result.target());
        assertEquals("sandbox", result.realm());
        assertEquals(REFERENCE, result.visibilityEvidenceReference());
        assertNull(result.providerClientId());
        assertNotNull(result.proofTime());
        assertEquals(3, calls.size());
    }

    @Test void exactDisabledWithHistoricalIdentityAndDirectReadIsDisabled() {
        targetBody = "[" + disabled(ID) + "]";
        var result = disabled().prove(target);
        assertEquals(Confinement.DISABLED, result.confinement());
        assertEquals(ID, result.providerClientId());
        assertEquals(REFERENCE, result.visibilityEvidenceReference());
        assertEquals(4, calls.size());
    }

    @Test void independentEvidenceCannotBeReplayedAcrossExecutions() {
        AtomicReference<Corroboration> saved = new AtomicReference<>();
        var proof = port(check -> Optional.of(saved.updateAndGet(previous -> previous == null
                ? observation(check, Confinement.ABSENT, null, null) : previous)));
        assertEquals(Confinement.ABSENT, proof.prove(target).confinement());
        refuse(Failure.INDEPENDENT_EVIDENCE_UNAVAILABLE, proof);
        assertEquals(3, calls.size());
    }

    @Test void staleFutureWrongRealmAndMissingReferenceRefusedBeforeNetwork() {
        List<Function<Check, Corroboration>> invalid = List.of(
                c -> new Corroboration(c, REFERENCE, c.requestedAt().minusSeconds(1), Confinement.ABSENT, null, null),
                c -> new Corroboration(c, REFERENCE, Instant.now().plusSeconds(60), Confinement.ABSENT, null, null),
                c -> new Corroboration(new Check(c.target(), c.providerOrigin(), "other-realm", c.adminClientId(), c.executionId(), c.requestedAt()), REFERENCE, Instant.now(), Confinement.ABSENT, null, null),
                c -> new Corroboration(new Check(c.target(), URI.create("https://other.invalid"), c.realm(), c.adminClientId(), c.executionId(), c.requestedAt()), REFERENCE, Instant.now(), Confinement.ABSENT, null, null),
                c -> new Corroboration(new Check(new Target(CLIENT, "OTHER", "C", UUID.randomUUID(), 4), c.providerOrigin(), c.realm(), c.adminClientId(), c.executionId(), c.requestedAt()), REFERENCE, Instant.now(), Confinement.ABSENT, null, null),
                c -> new Corroboration(c, null, Instant.now(), Confinement.ABSENT, null, null));
        for (var make : invalid) refuse(Failure.INDEPENDENT_EVIDENCE_UNAVAILABLE, port(c -> Optional.of(make.apply(c))));
        assertTrue(calls.isEmpty());
    }

    @Test void independentDisabledWithoutHistoricalUuidOrWithRecreatedUuidIsRefused() {
        for (UUID historical : new UUID[]{null, OTHER}) {
            refuse(Failure.CONTRADICTORY_EVIDENCE,
                    port(c -> Optional.of(observation(c, Confinement.DISABLED, ID, historical))));
        }
        assertTrue(calls.isEmpty());
    }

    @Test void providerAndIndependentObservationMustAgree() {
        refuse(Failure.CONTRADICTORY_EVIDENCE, disabled());
        targetBody = "[" + disabled(ID) + "]";
        refuse(Failure.CONTRADICTORY_EVIDENCE, absent());
        targetBody = "[" + disabled(OTHER) + "]";
        refuse(Failure.CONTRADICTORY_EVIDENCE, disabled());
    }

    @Test void nonemptyUnexpectedOrAmbiguousListNeverMeansAbsence() {
        for (String body : List.of("[null]", "[42]", "[{}]", "[" + disabled(ID).replace(CLIENT, "other-client") + "]",
                "[" + disabled(ID) + "," + disabled(ID) + "]", "[" + disabled(ID) + ",null]")) {
            targetBody = body;
            refuse(Failure.CONTRADICTORY_EVIDENCE, absent());
        }
    }

    @Test void missingMalformedOrActiveEnabledAndUnmanagedClientNeverMeansDisabled() {
        for (String body : List.of(disabled(ID).replace("\"enabled\":false,", ""),
                disabled(ID).replace("\"enabled\":false", "\"enabled\":null"),
                disabled(ID).replace("\"enabled\":false", "\"enabled\":\"false\""),
                disabled(ID).replace("\"enabled\":false", "\"enabled\":0"),
                disabled(ID).replace("\"enabled\":false", "\"enabled\":true"),
                disabled(ID).replace("sixpay.prov2.managed", "other.marker"),
                disabled(ID).replace("\"true\"", "true"),
                disabled(ID).replace(ID.toString(), "invalid-uuid"))) {
            targetBody = "[" + body + "]";
            refuse(Failure.CONTRADICTORY_EVIDENCE, disabled());
        }
    }

    @Test void directUuidReadMustConfirmExactDisabledRepresentation() {
        targetBody = "[" + disabled(ID) + "]";
        for (String body : List.of(disabled(OTHER), disabled(ID).replace(CLIENT, "other-client"),
                disabled(ID).replace("\"enabled\":false", "\"enabled\":true"), "[]", "null")) {
            directBody = body;
            refuse(Failure.CONTRADICTORY_EVIDENCE, disabled());
        }
        directStatus = 404;
        refuse(Failure.PROVIDER_UNAVAILABLE, disabled());
    }

    @Test void invalidJsonNullBodyDuplicateFieldsTrailingTokensAndWrongMediaTypeRefused() {
        for (String body : new String[]{null, "", "null", "{}", "[", "[] {}",
                "[" + disabled(ID).replace("\"enabled\":false", "\"enabled\":true,\"enabled\":false") + "]"}) {
            targetBody = body;
            refuse(Failure.PROVIDER_UNAVAILABLE, absent());
        }
        targetBody = "[]";
        targetContentType = "text/plain";
        refuse(Failure.PROVIDER_UNAVAILABLE, absent());
    }

    @Test void statusErrorsRedirectAndNoContentNeverMeanAbsenceAndAreNotRetried() {
        for (int status : new int[]{401, 403, 404, 429, 500, 503, 302, 204}) {
            calls.clear();
            targetStatus = status;
            refuse(status == 401 ? Failure.PROVIDER_UNAUTHORIZED : status == 403
                    ? Failure.PROVIDER_FORBIDDEN : Failure.PROVIDER_UNAVAILABLE, absent());
            assertEquals(3, calls.size());
        }
    }

    @Test void malformedTokenOrFailedAdminSelfLookupRefused() {
        tokenBody = "{\"access_token\":\"\"}";
        refuse(Failure.PROVIDER_UNAUTHORIZED, absent());
        assertEquals(1, calls.size());
        calls.clear();
        tokenBody = "{\"access_token\":\"synthetic-token\"}";
        adminBody = "[]";
        refuse(Failure.CONTRADICTORY_EVIDENCE, absent());
        assertEquals(2, calls.size());
    }
}
