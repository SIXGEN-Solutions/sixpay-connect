package com.sixpay.administration.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record PartnerM2mEmergencyRevocationRequest(
        @NotBlank @Size(max = 128) String clientId,
        @NotBlank @Size(max = 64) String partnerIdentifier,
        @NotBlank @Size(max = 150) String correlationId) { }
