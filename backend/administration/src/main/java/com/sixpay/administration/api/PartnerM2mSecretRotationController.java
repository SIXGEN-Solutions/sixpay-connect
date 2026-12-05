package com.sixpay.administration.api;

import com.sixpay.administration.api.dto.PartnerM2mSecretRotationRequest;
import com.sixpay.administration.application.model.PartnerM2mSecretRotationView;
import com.sixpay.administration.application.port.input.PartnerM2mSecretRotationUseCase;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Disabled by default; no bearer response ever contains a credential. */
@RestController
@ConditionalOnProperty(prefix = "sixpay.administration.m2m-rotation", name = "enabled", havingValue = "true")
@RequestMapping("/internal/api/v1/administration/m2m-lifecycle/rotations")
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "bearerAuth")
public final class PartnerM2mSecretRotationController {
    private final PartnerM2mSecretRotationUseCase rotations;
    public PartnerM2mSecretRotationController(PartnerM2mSecretRotationUseCase rotations) {
        this.rotations = rotations;
    }
    @PostMapping
    public ResponseEntity<PartnerM2mSecretRotationView> start(
            @Valid @RequestBody PartnerM2mSecretRotationRequest request) {
        return ResponseEntity.accepted().body(rotations.start(
                request.clientId(), request.partnerIdentifier(), request.correlationId()));
    }
    @PostMapping("/finalizations")
    public ResponseEntity<PartnerM2mSecretRotationView> finalizeRotation(
            @Valid @RequestBody PartnerM2mSecretRotationRequest request) {
        return ResponseEntity.ok(rotations.finalizeRotation(
                request.clientId(), request.partnerIdentifier(), request.correlationId()));
    }
}
