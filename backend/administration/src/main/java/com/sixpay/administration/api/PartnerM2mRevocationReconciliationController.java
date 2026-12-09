package com.sixpay.administration.api;

import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase;
import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase.Command;
import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase.Result;
import com.sixpay.security.application.port.input.RevocationReconciliationHttpBoundary;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import java.util.Set;
import java.util.Map;

@RestController
@ConditionalOnProperty(prefix = "sixpay.administration.keycloak", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "sixpay.administration.m2m-recovery", name = "maintenance-enabled", havingValue = "true")
@PreAuthorize("hasRole('ADMIN')")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "sessionAuth")
public class PartnerM2mRevocationReconciliationController {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Set<String> FIELDS = Set.of("clientId", "partnerIdentifier", "correlationId",
            "expectedStatus", "expectedVersion", "priorWorkersStopped");
    private final PartnerM2mRevocationReconciliationUseCase useCase;
    private final RevocationReconciliationHttpBoundary boundary;
    public PartnerM2mRevocationReconciliationController(PartnerM2mRevocationReconciliationUseCase useCase,
            RevocationReconciliationHttpBoundary boundary) {
        this.useCase = java.util.Objects.requireNonNull(useCase);
        this.boundary = java.util.Objects.requireNonNull(boundary);
    }
    @PostMapping(value = RevocationReconciliationHttpBoundary.PATH, consumes = "application/json", produces = "application/json")
    @io.swagger.v3.oas.annotations.Operation(operationId = "reconcilePartnerM2mEmergencyRevocation")
    public Result reconcile(@RequestBody String body, HttpServletRequest request) {
        // An alternate/stateless/insecure chain cannot establish the verified marker.
        if (!boundary.isVerified(request))
            throw new AccessDeniedException("Human ADMIN session required");
        return useCase.reconcile(parse(body));
    }
    static Command parse(String body) {
        final Object decoded;
        try { decoded = JSON.readValue(body, Object.class); }
        catch (RuntimeException invalid) { throw invalid(); }
        if (!(decoded instanceof Map<?, ?> node) || !node.keySet().equals(FIELDS)) throw invalid();
        String client = required(node, "clientId", 128);
        String partner = required(node, "partnerIdentifier", 64);
        String correlation = required(node, "correlationId", 150);
        String status = required(node, "expectedStatus", 32);
        Object version = node.get("expectedVersion");
        if (!client.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}") || !"REMOTE_IN_FLIGHT".equals(status)
                || !(version instanceof Integer || version instanceof Long)
                || !Boolean.TRUE.equals(node.get("priorWorkersStopped"))) throw invalid();
        long expectedVersion = ((Number) version).longValue();
        if (expectedVersion < 0 || expectedVersion > Long.MAX_VALUE - 2) throw invalid();
        return new Command(client, partner, correlation, status, expectedVersion, true);
    }
    private static String required(Map<?, ?> node, String name, int max) {
        if (!(node.get(name) instanceof String value) || value.isBlank() || value.length() > max
                || !value.equals(value.strip()) || value.chars().anyMatch(Character::isISOControl)) throw invalid();
        return value;
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid reconciliation request"); }
}
