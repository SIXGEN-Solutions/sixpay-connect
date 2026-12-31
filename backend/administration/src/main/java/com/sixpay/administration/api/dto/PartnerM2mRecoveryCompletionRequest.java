package com.sixpay.administration.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@JsonIgnoreProperties(ignoreUnknown = false)
public record PartnerM2mRecoveryCompletionRequest(
        @NotBlank @Size(max = 128) @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._-]{0,127}") String clientId,
        @NotBlank @Size(max = 64) String partnerIdentifier,
        @NotBlank @Size(max = 150) String correlationId,
        @NotBlank @Pattern(regexp = "UNKNOWN|REMOTE_IN_FLIGHT|SECURITY_IN_FLIGHT") String expectedStatus,
        @AssertTrue boolean priorWorkersStopped) { }
