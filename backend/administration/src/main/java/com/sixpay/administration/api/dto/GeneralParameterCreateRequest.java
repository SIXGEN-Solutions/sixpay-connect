package com.sixpay.administration.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record GeneralParameterCreateRequest(
        @NotBlank @Size(max = 64) String typeCode,
        @NotBlank @Size(max = 256) String valeurCode,
        @Size(max = 512) String description,
        @NotBlank @Size(max = 1024) String reason
) { }
