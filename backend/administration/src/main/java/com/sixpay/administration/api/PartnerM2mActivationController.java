package com.sixpay.administration.api;

import com.sixpay.administration.api.dto.PartnerM2mActivationRequest;
import com.sixpay.administration.application.model.PartnerM2mActivationView;
import com.sixpay.administration.application.port.input.PartnerM2mActivationUseCase;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(prefix = "sixpay.administration.keycloak", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "sixpay.administration.m2m-recovery", name = "maintenance-enabled", havingValue = "false", matchIfMissing = true)
@RequestMapping("/internal/api/v1/administration/m2m-lifecycle/activations")
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "bearerAuth")
public class PartnerM2mActivationController {
    private final PartnerM2mActivationUseCase useCase;
    public PartnerM2mActivationController(PartnerM2mActivationUseCase useCase) { this.useCase = useCase; }
    @PostMapping
    public ResponseEntity<PartnerM2mActivationView> activate(@Valid @RequestBody PartnerM2mActivationRequest request) {
        return ResponseEntity.ok(useCase.activate(request.clientId(), request.partnerIdentifier(), request.correlationId()));
    }
}
