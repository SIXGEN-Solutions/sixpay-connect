package com.sixpay.administration.application.model;

/** No tokens, credentials or scopes may appear here. */
public record PartnerM2mActivationView(String clientId, String partnerIdentifier,
        boolean keycloakEnabled, boolean machineAssociationEnabled) { }
