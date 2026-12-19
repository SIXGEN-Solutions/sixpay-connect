package com.sixpay.administration.api;

import com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase;
import com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.Page;
import com.sixpay.security.application.port.input.RevocationReconciliationHttpBoundary;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@ConditionalOnProperty(prefix = "sixpay.administration.keycloak", name = "enabled", havingValue = "true")
@PreAuthorize("hasRole('ADMIN')")
@io.swagger.v3.oas.annotations.security.SecurityRequirement(name = "sessionAuth")
public class PartnerM2mRevocationConsultationController {
    private final PartnerM2mRevocationConsultationUseCase useCase;
    private final RevocationReconciliationHttpBoundary boundary;
    public PartnerM2mRevocationConsultationController(PartnerM2mRevocationConsultationUseCase useCase,
            RevocationReconciliationHttpBoundary boundary) {
        this.useCase = useCase; this.boundary = boundary;
    }
    @GetMapping(value = RevocationReconciliationHttpBoundary.PATH, produces = "application/json")
    @io.swagger.v3.oas.annotations.Operation(operationId = "listPartnerM2mRevocationReconciliations")
    public Page list(@RequestParam(name="clientId", required=false) String clientId,
            @RequestParam(name="partnerIdentifier", required=false) String partnerIdentifier,
            @RequestParam(name="page", defaultValue="0") int page,
            @RequestParam(name="size", defaultValue="20") int size, HttpServletRequest request) {
        verify(request);
        return useCase.list(clientId, partnerIdentifier, page, size);
    }
    @GetMapping(value = RevocationReconciliationHttpBoundary.PATH + "/{operationId}", produces = "application/json")
    @io.swagger.v3.oas.annotations.Operation(operationId = "getPartnerM2mRevocationReconciliation")
    public ResponseEntity<?> diagnose(@PathVariable("operationId") UUID operationId, HttpServletRequest request) {
        verify(request);
        var diagnostic = useCase.diagnose(operationId);
        if (diagnostic.isPresent()) return ResponseEntity.ok(diagnostic.get());
        return ResponseEntity.status(org.springframework.http.HttpStatus.NOT_FOUND)
                .contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                .body(org.springframework.http.ProblemDetail.forStatusAndDetail(
                        org.springframework.http.HttpStatus.NOT_FOUND, "Reconciliation operation not found"));
    }
    private void verify(HttpServletRequest request) {
        if (!boundary.isVerified(request)) throw new AccessDeniedException("Human ADMIN session required");
    }
}
