package com.sixpay.administration.api;

import com.sixpay.administration.api.dto.PartnerM2mEmergencyRevocationRequest;
import com.sixpay.administration.application.model.PartnerM2mEmergencyRevocationView;
import com.sixpay.administration.application.port.input.PartnerM2mEmergencyRevocationUseCase;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@ConditionalOnProperty(prefix = "sixpay.administration.keycloak", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "sixpay.administration.m2m-recovery", name = "maintenance-enabled", havingValue = "false", matchIfMissing = true)
@RequestMapping("/internal/api/v1/administration/m2m-lifecycle/revocations")
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "bearerAuth")
public final class PartnerM2mEmergencyRevocationController {
    private final PartnerM2mEmergencyRevocationUseCase useCase;
    public PartnerM2mEmergencyRevocationController(PartnerM2mEmergencyRevocationUseCase useCase) {
        this.useCase = useCase;
    }
    @PostMapping
    public ResponseEntity<PartnerM2mEmergencyRevocationView> revoke(
            @Valid @RequestBody PartnerM2mEmergencyRevocationRequest request) {
        return ResponseEntity.ok(useCase.revoke(request.clientId(), request.partnerIdentifier(), request.correlationId()));
    }
}
