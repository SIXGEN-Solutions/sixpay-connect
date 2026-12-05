package com.sixpay.administration.application.model;

/** Safe, disabled-only result; contains no provider token or client secret. */
public record PartnerM2mProvisioningView(
        String clientId, String partnerIdentifier, boolean keycloakEnabled,
        boolean machineAssociationEnabled) { }
