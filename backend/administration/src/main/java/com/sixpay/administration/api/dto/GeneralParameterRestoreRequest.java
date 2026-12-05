package com.sixpay.administration.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record GeneralParameterRestoreRequest(
        @NotNull UUID targetHistoryId,
        @NotBlank @Size(max = 256) String expectedCurrentValue,
        @Size(max = 512) String expectedCurrentDescription,
        @NotBlank @Size(max = 1024) String reason
) { }
