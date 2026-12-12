package com.sixpay.administration.api;

import com.sixpay.administration.api.dto.PartnerM2mProvisioningRequest;
import com.sixpay.administration.application.model.PartnerM2mProvisioningView;
import com.sixpay.administration.application.port.input.PartnerM2mProvisioningUseCase;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/** Deliberately exposes only the approved disabled-only provisioning command. */
@RestController
@ConditionalOnProperty(prefix = "sixpay.administration.keycloak", name = "enabled", havingValue = "true")
@RequestMapping("/internal/api/v1/administration/m2m-provisioning")
@PreAuthorize("hasRole('ADMIN')")
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "M2M provisioning", description = "ADMIN-only disabled provisioning")
public class PartnerM2mProvisioningController {
    private final PartnerM2mProvisioningUseCase provisioning;

    public PartnerM2mProvisioningController(PartnerM2mProvisioningUseCase provisioning) {
        this.provisioning = Objects.requireNonNull(provisioning);
    }

    @PostMapping
    public ResponseEntity<PartnerM2mProvisioningView> provisionDisabled(
            @Valid @RequestBody PartnerM2mProvisioningRequest request) {
        PartnerM2mProvisioningView result = provisioning.provisionDisabled(
                request.clientId(), request.partnerIdentifier(), request.correlationId());
        return ResponseEntity.ok(result);
    }
}
