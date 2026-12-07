package com.sixpay.administration.api;

import com.sixpay.administration.application.service.PartnerM2mEntitlementProjectionService;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase.PolicyView;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase.ReplaceCommand;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authorization.M2mEntitlementCatalog;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@Profile("m2m-local & !production & !preproduction & !dev & !standalone")
@ConditionalOnProperty(prefix = "sixpay.administration.m2m-entitlements", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "sixpay.administration.keycloak", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "sixpay.administration.m2m-recovery", name = "maintenance-enabled", havingValue = "false", matchIfMissing = true)
@RequestMapping("/internal/api/v1/administration/m2m-entitlements")
@PreAuthorize("hasRole('ADMIN')")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "sessionAuth")
public class PartnerM2mEntitlementsController {
    private final PartnerM2mEntitlementProjectionService service;
    public PartnerM2mEntitlementsController(PartnerM2mEntitlementProjectionService service) {
        this.service = service;
    }
    @GetMapping("/{clientId}")
    public PolicyView get(@PathVariable String clientId, HttpServletRequest request) {
        requireSession(request);
        validateClient(clientId);
        return service.get(clientId);
    }
    @PutMapping("/{clientId}")
    public PolicyView replace(@PathVariable String clientId, @RequestBody Map<String, Object> body,
            HttpServletRequest request) {
        requireSession(request);
        validateClient(clientId);
        return service.replace(clientId, parse(body));
    }
    private static void validateClient(String clientId) {
        if (!clientId.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))
            throw new IllegalArgumentException("Invalid client identifier");
    }
    // Require the actual persisted human session, not merely a canonical bearer principal.
    private static void requireSession(HttpServletRequest request) {
        var session = request.getSession(false);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (request.getHeader("Authorization") != null || session == null || auth == null
                || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof AuthenticatedUser user)
                || user.passwordChangeRequired() || !user.hasAuthority("ROLE_ADMIN")
                || !(session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)
                        instanceof SecurityContext saved) || !auth.equals(saved.getAuthentication())) {
            throw new AccessDeniedException("Human ADMIN session required");
        }
    }
    static ReplaceCommand parse(Map<String, Object> body) {
        if (body == null || !body.keySet().equals(Set.of("partnerIdentifier", "scopes", "expectedVersion", "correlationId", "reason"))
                || !(body.get("scopes") instanceof List<?> raw) || raw.size() > 5
                || raw.stream().anyMatch(value -> !(value instanceof String)))
            throw new IllegalArgumentException("Invalid entitlement request");
        var scopes = raw.stream().map(String.class::cast).toList();
        M2mEntitlementCatalog.validate(scopes);
        if (Set.copyOf(scopes).size() != scopes.size()) throw new IllegalArgumentException("Duplicate scope");
        Object value = body.get("expectedVersion");
        if (!(value instanceof Integer || value instanceof Long)) throw new IllegalArgumentException("Invalid version");
        long version = ((Number) value).longValue();
        if (version < 0 || version == Long.MAX_VALUE) throw new IllegalArgumentException("Invalid version");
        return new ReplaceCommand(text(body, "partnerIdentifier", 64), scopes, version,
                text(body, "correlationId", 150), text(body, "reason", 500));
    }
    private static String text(Map<String, Object> body, String field, int max) {
        if (!(body.get(field) instanceof String value) || value.isBlank() || value.length() > max
                || !value.equals(value.strip()) || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid entitlement metadata");
        return value;
    }
}
