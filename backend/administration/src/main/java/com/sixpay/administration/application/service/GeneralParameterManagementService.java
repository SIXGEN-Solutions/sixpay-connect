package com.sixpay.administration.application.service;

import java.time.Instant;
import com.sixpay.administration.application.port.input.GeneralParameterManagementUseCase;
import com.sixpay.administration.application.port.output.GeneralParameterManagementPort;
import com.sixpay.administration.domain.model.GeneralParameter;
import com.sixpay.administration.application.model.GeneralParameterPage;
import com.sixpay.administration.domain.model.GeneralParameterChange;
import com.sixpay.common.time.TimeProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class GeneralParameterManagementService implements GeneralParameterManagementUseCase {
    private final GeneralParameterManagementPort port;
    private final TimeProvider clock;

    public GeneralParameterManagementService(GeneralParameterManagementPort port, TimeProvider clock) {
        this.port = Objects.requireNonNull(port);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public GeneralParameterPage<GeneralParameter> search(String query, int page, int size) {
        return port.search(query == null ? "" : query.strip(), page, size);
    }

    @Override
    public GeneralParameter get(String code) {
        return port.find(required(code, "typeCode", 64))
                .orElseThrow(() -> new GeneralParameterMissingException(code));
    }

    @Override
    @Transactional
    public GeneralParameter create(String code, String value, String description, String reason, String actor) {
        String key = required(code, "typeCode", 64);
        String normalizedValue = required(value, "valeurCode", 256);
        String normalizedDescription = optional(description, 512);
        String normalizedReason = required(reason, "reason", 1024);
        String normalizedActor = required(actor, "actor", 256);
        if (!key.matches("[A-Za-z0-9_.-]+") || key.equalsIgnoreCase("history")) {
            throw new IllegalArgumentException("typeCode contains unsupported characters");
        }
        if (port.find(key).isPresent()) {
            throw new GeneralParameterConflictException(key);
        }
        GeneralParameter parameter = new GeneralParameter(key, normalizedValue, normalizedDescription);
        // A concurrent insert is prevented by the existing type_code database primary key.
        port.insert(parameter);
        port.appendHistory(new GeneralParameterChange(UUID.randomUUID(), key, "CREATE", null,
                normalizedValue, null, normalizedDescription, normalizedActor, normalizedReason, clock.now()));
        return parameter;
    }

    @Override
    @Transactional
    public GeneralParameter update(String code, String value, String description, String reason, String actor) {
        String key = required(code, "typeCode", 64);
        String normalizedValue = required(value, "valeurCode", 256);
        String normalizedDescription = optional(description, 512);
        String normalizedReason = required(reason, "reason", 1024);
        String normalizedActor = required(actor, "actor", 256);
        GeneralParameter current = port.findForUpdate(key)
                .orElseThrow(() -> new GeneralParameterMissingException(key));
        GeneralParameter next = new GeneralParameter(key, normalizedValue, normalizedDescription);
        if (current.equals(next)) {
            return current;
        }
        port.replace(next);
        port.appendHistory(new GeneralParameterChange(UUID.randomUUID(), key, "UPDATE", current.valeurCode(),
                next.valeurCode(), current.description(), next.description(), normalizedActor,
                normalizedReason, clock.now()));
        return next;
    }

    @Override
    @Transactional
    public GeneralParameter restore(String code, UUID targetHistoryId,
            String expectedCurrentValue, String expectedCurrentDescription,
            String reason, String actor) {
        String key = required(code, "typeCode", 64);
        if (targetHistoryId == null) {
            throw new IllegalArgumentException("targetHistoryId is required");
        }
        String normalizedExpected = required(expectedCurrentValue, "expectedCurrentValue", 256);
        String normalizedDescription = optional(expectedCurrentDescription, 512);
        String normalizedReason = required(reason, "reason", 1024);
        String normalizedActor = required(actor, "actor", 256);

        // Acquire the same row lock used by UPDATE. Read the source in this transaction.
        GeneralParameter current = port.findForUpdate(key)
                .orElseThrow(() -> new GeneralParameterMissingException(key));
        GeneralParameterChange source = port.findHistory(targetHistoryId)
                .filter(change -> key.equals(change.typeCode()))
                .orElseThrow(() -> new GeneralParameterHistoryMissingException(targetHistoryId));
        if (!current.valeurCode().equals(normalizedExpected)
                || !Objects.equals(current.description(), normalizedDescription)) {
            throw new GeneralParameterStaleException(key);
        }
        GeneralParameter target = new GeneralParameter(key, source.newValue(), source.newDescription());
        if (current.equals(target)) {
            return current;
        }
        port.replace(target);
        port.appendHistory(new GeneralParameterChange(UUID.randomUUID(), key, "RESTORE",
                current.valeurCode(), target.valeurCode(), current.description(), target.description(),
                normalizedActor, normalizedReason, clock.now(), targetHistoryId));
        return target;
    }

    @Override
    public GeneralParameterPage<GeneralParameterChange> history(String code, int page, int size) {
        String key = required(code, "typeCode", 64);
        if (port.find(key).isEmpty()) {
            throw new GeneralParameterMissingException(key);
        }
        return port.history(key, page, size);
    }

    @Override
    public GeneralParameterPage<GeneralParameterChange> globalHistory(String code, String actor, String operation, Instant from, Instant to, int page, int size) {
        String normalizedOperation = operation == null ? "" : operation.strip().toUpperCase(java.util.Locale.ROOT);
        if (!normalizedOperation.isEmpty() && !normalizedOperation.equals("CREATE") && !normalizedOperation.equals("UPDATE") && !normalizedOperation.equals("RESTORE")) {
            throw new IllegalArgumentException("operation must be CREATE, UPDATE or RESTORE");
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("from must not be after to");
        }
        return port.globalHistory(code == null ? "" : code.strip(),
                actor == null ? "" : actor.strip(), normalizedOperation, from, to, page, size);
    }

    private static String required(String raw, String field, int limit) {
        if (raw == null || raw.isBlank() || raw.strip().length() > limit) {
            throw new IllegalArgumentException(field + " must have between 1 and " + limit + " characters");
        }
        return raw.strip();
    }

    private static String optional(String raw, int limit) {
        if (raw == null || raw.isBlank()) return null;
        if (raw.strip().length() > limit) throw new IllegalArgumentException("description too long");
        return raw.strip();
    }

    public static final class GeneralParameterHistoryMissingException extends RuntimeException {
        public GeneralParameterHistoryMissingException(UUID id) {
            super("General parameter historical entry not found: " + id);
        }
    }

    public static final class GeneralParameterStaleException extends RuntimeException {
        public GeneralParameterStaleException(String key) {
            super("General parameter has changed since it was loaded: " + key);
        }
    }

    public static final class GeneralParameterMissingException extends RuntimeException {
        public GeneralParameterMissingException(String key) { super("General parameter not found: " + key); }
    }

    public static final class GeneralParameterConflictException extends RuntimeException {
        public GeneralParameterConflictException(String key) { super("General parameter already exists: " + key); }
    }
}
