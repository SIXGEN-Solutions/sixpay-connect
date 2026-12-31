package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort.Check;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.*;
import com.sixpay.administration.infrastructure.keycloak.IndependentKeycloakCorroborationAdapter.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class LocalCorroborationEvidenceRetentionTest {
    @TempDir Path directory;
    private byte[] key;
    private LocalCorroborationEvidenceRetention store;
    @BeforeEach void setup() throws Exception {
        directory = directory.toRealPath();
        var posix = Files.getFileAttributeView(directory, PosixFileAttributeView.class);
        if (posix != null) Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        else {
            var acl = Files.getFileAttributeView(directory, AclFileAttributeView.class);
            org.junit.jupiter.api.Assumptions.assumeTrue(acl != null, "No supported ACL view");
            acl.setAcl(List.of(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(acl.getOwner())
                    .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                    .setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT).build()));
        }
        key = new byte[32]; new java.security.SecureRandom().nextBytes(key);
        store = new LocalCorroborationEvidenceRetention(directory, key);
    }
    private Observation observation(Confinement state, UUID current, UUID historical, Instant time) {
        var c = new Check(new Target("fixture", "PARTNER", "correlation", UUID.randomUUID(), 3),
                URI.create("http://127.0.0.1:8180"), "test", "admin", UUID.randomUUID(), time);
        return new Observation(c, new Qualification(c, "verifier", UUID.randomUUID(), UUID.randomUUID(), historical),
                Instant.now(), state, current);
    }
    private Observation absent() { return observation(Confinement.ABSENT, null, null, Instant.now()); }
    private Path path(UUID id) { return directory.resolve(id + ".evidence"); }
    @Test void retainAndReadBack() {
        var o = absent(); var id = store.retain(o).orElseThrow();
        String payload = new String(store.verifiedPayload(id).orElseThrow(), StandardCharsets.UTF_8);
        assertTrue(payload.contains("execution=" + o.check().executionId()));
        assertTrue(payload.contains("claimVersion=3\n"));
        assertTrue(payload.contains("visibilityReference=" + o.qualification().visibilityReference()));
        assertTrue(payload.contains("exclusionReference=" + o.qualification().exclusionReference()));
        assertTrue(payload.contains("confinement=ABSENT\n"));
    }
    @Test void disabledRetainsHistoricalIdentity() {
        UUID client = UUID.randomUUID();
        var id = store.retain(observation(Confinement.DISABLED, client, client, Instant.now())).orElseThrow();
        String payload = new String(store.verifiedPayload(id).orElseThrow(), StandardCharsets.UTF_8);
        assertTrue(payload.contains("historicalId=" + client));
        assertTrue(payload.contains("providerId=" + client));
    }
    @Test void rejectsMissingHistoricalIdentity() {
        assertTrue(store.retain(observation(Confinement.DISABLED, UUID.randomUUID(), null, Instant.now())).isEmpty());
    }
    @Test void rejectsStaleObservation() {
        assertTrue(store.retain(observation(Confinement.ABSENT, null, null, Instant.now().minusSeconds(61))).isEmpty());
    }
    @Test void rejectsTampering() throws Exception {
        UUID id = store.retain(absent()).orElseThrow();
        byte[] bytes = Files.readAllBytes(path(id)); bytes[10] ^= 1; Files.write(path(id), bytes);
        assertTrue(store.verifiedPayload(id).isEmpty());
    }
    @Test void rejectsWrongKey() {
        UUID id = store.retain(absent()).orElseThrow();
        byte[] other = key.clone(); other[0] ^= 1;
        assertTrue(new LocalCorroborationEvidenceRetention(directory, other).verifiedPayload(id).isEmpty());
    }
    @Test void refusesSubstitutedReference() throws Exception {
        UUID id = store.retain(absent()).orElseThrow(), other = UUID.randomUUID();
        Files.copy(path(id), path(other), StandardCopyOption.COPY_ATTRIBUTES);
        assertTrue(store.verifiedPayload(other).isEmpty());
    }
    @Test void refusesMissingArchive() {
        assertThrows(IllegalStateException.class, () -> new LocalCorroborationEvidenceRetention(directory.resolve("missing"), key));
    }
    @Test void uniqueReferencesNeverOverwrite() {
        UUID first = store.retain(absent()).orElseThrow(), second = store.retain(absent()).orElseThrow();
        assertNotEquals(first, second); assertTrue(store.verifiedPayload(first).isPresent());
    }
}
