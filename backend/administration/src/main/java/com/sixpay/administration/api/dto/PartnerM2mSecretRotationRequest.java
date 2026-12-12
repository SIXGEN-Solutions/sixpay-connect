package com.sixpay.administration.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record PartnerM2mSecretRotationRequest(
        @NotBlank @Size(max = 128) @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._-]{0,127}") String clientId,
        @NotBlank @Size(max = 64) String partnerIdentifier,
        @NotBlank @Size(max = 150) String correlationId) { }
