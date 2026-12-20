package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.infrastructure.keycloak.IndependentKeycloakCorroborationAdapter.EvidenceRetention;
import com.sixpay.administration.infrastructure.keycloak.IndependentKeycloakCorroborationAdapter.Observation;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.Confinement;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Local authenticated evidence archive. Not an authority for IAM or exclusion. */
final class LocalCorroborationEvidenceRetention implements EvidenceRetention {
    private static final int MAX_BYTES = 16384;
    private final Path directory;
    private final SecretKeySpec key;

    LocalCorroborationEvidenceRetention(Path directory, byte[] key) {
        if (directory == null || !directory.isAbsolute() || key == null || key.length != 32) {
            throw invalid();
        }
        this.directory = directory.normalize();
        this.key = new SecretKeySpec(key, "HmacSHA256");
        try { checkDirectory(); }
        catch (IOException | RuntimeException ex) { throw invalid(); }
    }

    @Override public Optional<UUID> retain(Observation observation) {
        try {
            checkDirectory();
            UUID reference = UUID.randomUUID();
            byte[] payload = encode(reference, observation);
            byte[] envelope = envelope(payload);
            if (envelope.length > MAX_BYTES) return Optional.empty();
            Path path = path(reference);
            // CREATE_NEW never overwrites; a crash may leave an invalid, unreferenced file.
            // Only authenticated, fully read-back records can be returned as evidence.
            try (var channel = FileChannel.open(path, Set.of(StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS), creationAttributes())) {
                var bytes = ByteBuffer.wrap(envelope);
                while (bytes.hasRemaining()) channel.write(bytes);
                channel.force(true);
            }
            // On POSIX, persist directory entry as well. Windows lacks portable directory fsync.
            if (Files.getFileAttributeView(directory, PosixFileAttributeView.class) != null) {
                try (var channel = FileChannel.open(directory, StandardOpenOption.READ)) { channel.force(true); }
            }
            if (!verifiedPayload(reference).filter(value -> MessageDigest.isEqual(value, payload)).isPresent()) {
                return Optional.empty();
            }
            return Optional.of(reference);
        } catch (IOException | GeneralSecurityException | RuntimeException ex) {
            return Optional.empty();
        }
    }

    /** Offline/internal integrity verification, not a runtime trust or replay mechanism. */
    Optional<byte[]> verifiedPayload(UUID reference) {
        try {
            checkDirectory();
            Path path = path(reference);
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
            checkPermissions(path, false);
            byte[] bytes;
            try (var channel = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
                if (channel.size() > MAX_BYTES) return Optional.empty();
                var buffer = ByteBuffer.allocate(MAX_BYTES + 1);
                while (buffer.hasRemaining() && channel.read(buffer) != -1) { }
                if (buffer.position() > MAX_BYTES) return Optional.empty();
                bytes = java.util.Arrays.copyOf(buffer.array(), buffer.position());
            }
            String[] fields = new String(bytes, StandardCharsets.US_ASCII).split("\n", -1);
            if (fields.length != 3 || !fields[2].isEmpty()) return Optional.empty();
            byte[] payload = Base64.getDecoder().decode(fields[0]);
            byte[] signature = Base64.getDecoder().decode(fields[1]);
            if (!MessageDigest.isEqual(signature, sign(payload))) return Optional.empty();
            if (!new String(payload, StandardCharsets.UTF_8).startsWith("version=1\nreference=" + reference + "\n")) {
                return Optional.empty();
            }
            return Optional.of(payload);
        } catch (IOException | GeneralSecurityException | RuntimeException ex) {
            return Optional.empty();
        }
    }

    private byte[] encode(UUID reference, Observation o) {
        var c = o.check(); var q = o.qualification(); var t = c.target();
        Instant now = Instant.now();
        if (!c.equals(q.check()) || q.visibilityReference() == null || q.exclusionReference() == null
                || c.executionId() == null || t.operationId() == null || t.claimVersion() <= 0
                || o.observedAt().isBefore(c.requestedAt()) || o.observedAt().isAfter(now)
                || Duration.between(c.requestedAt(), now).compareTo(Duration.ofMinutes(1)) > 0
                || o.confinement() == null || c.adminClientId().equals(q.verifierClientId())
                || (o.confinement() == Confinement.ABSENT && o.providerClientId() != null)
                || (o.confinement() == Confinement.DISABLED && (o.providerClientId() == null
                    || !o.providerClientId().equals(q.historicalProviderClientId())))) throw invalid();
        // Fixed field order. Encode free-form strings to prevent delimiter injection.
        String payload = "version=1\nreference=" + reference + "\n"
                + "origin=" + field(c.providerOrigin().toString()) + "\nrealm=" + field(c.realm())
                + "\nruntime=" + field(c.adminClientId()) + "\nverifier=" + field(q.verifierClientId())
                + "\nclient=" + field(t.clientId()) + "\npartner=" + field(t.partnerIdentifier())
                + "\ncorrelation=" + field(t.correlationId()) + "\noperation=" + t.operationId()
                + "\nclaimVersion=" + t.claimVersion() + "\nexecution=" + c.executionId()
                + "\nrequestedAt=" + c.requestedAt() + "\nobservedAt=" + o.observedAt()
                + "\nvisibilityReference=" + q.visibilityReference() + "\nexclusionReference=" + q.exclusionReference()
                + "\nconfinement=" + o.confinement() + "\nproviderId=" + nullable(o.providerClientId())
                + "\nhistoricalId=" + nullable(q.historicalProviderClientId()) + "\n";
        return payload.getBytes(StandardCharsets.UTF_8);
    }

    private static String nullable(UUID id) { return id == null ? "" : id.toString(); }
    private static String field(String value) {
        if (value == null || value.isBlank() || value.length() > 512) throw invalid();
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
    private byte[] sign(byte[] payload) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256"); mac.init(key); return mac.doFinal(payload);
    }
    private byte[] envelope(byte[] payload) throws GeneralSecurityException {
        return (Base64.getEncoder().encodeToString(payload) + "\n"
                + Base64.getEncoder().encodeToString(sign(payload)) + "\n").getBytes(StandardCharsets.US_ASCII);
    }
    private Path path(UUID id) { return directory.resolve(id.toString() + ".evidence"); }

    private void checkDirectory() throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                || !directory.equals(directory.toRealPath())) throw invalid();
        checkPermissions(directory, true);
    }
    private static void checkPermissions(Path path, boolean directory) throws IOException {
        var posix = Files.getFileAttributeView(path, PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
        if (posix != null) {
            var allowed = directory ? PosixFilePermissions.fromString("rwx------")
                    : PosixFilePermissions.fromString("rw-------");
            if (!posix.readAttributes().permissions().equals(allowed)) throw invalid();
            return;
        }
        var acl = Files.getFileAttributeView(path, AclFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
        if (acl == null) throw invalid();
        // Conservative Windows policy: no ALLOW entry for any principal other than owner.
        // The directory must be provisioned by the operator, including inherited ACLs.
        var owner = acl.getOwner();
        if (acl.getAcl().stream().anyMatch(entry -> entry.type() == AclEntryType.ALLOW
                && !owner.equals(entry.principal()))) throw invalid();
    }
    private FileAttribute<?>[] creationAttributes() {
        if (Files.getFileAttributeView(directory, PosixFileAttributeView.class) != null) {
            return new FileAttribute<?>[]{PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))};
        }
        return new FileAttribute<?>[0]; // Windows inherits the prequalified restricted directory ACL.
    }
    private static IllegalStateException invalid() { return new IllegalStateException("Invalid local evidence archive"); }
}
