package com.sixpay.administration.api;

import com.sixpay.administration.api.dto.PartnerM2mRecoveryCompletionRequest;
import com.sixpay.administration.application.model.PartnerM2mActivationView;
import com.sixpay.administration.application.port.input.PartnerM2mRecoveryCompletionUseCase;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Exposed ONLY in an isolated, operator-controlled maintenance runtime. */
@RestController
@ConditionalOnProperty(prefix = "sixpay.administration.m2m-recovery", name = "maintenance-enabled", havingValue = "true")
@RequestMapping("/internal/api/v1/administration/m2m-lifecycle/activations/reconciliations")
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "bearerAuth")
public class PartnerM2mRecoveryCompletionController {
    private final PartnerM2mRecoveryCompletionUseCase useCase;
    public PartnerM2mRecoveryCompletionController(PartnerM2mRecoveryCompletionUseCase useCase) {
        this.useCase = useCase;
    }
    @PostMapping
    public ResponseEntity<PartnerM2mActivationView> complete(
            @Valid @RequestBody PartnerM2mRecoveryCompletionRequest request) {
        return ResponseEntity.ok(useCase.complete(request.clientId(), request.partnerIdentifier(),
                request.correlationId(), request.expectedStatus(), request.priorWorkersStopped()));
    }
}
