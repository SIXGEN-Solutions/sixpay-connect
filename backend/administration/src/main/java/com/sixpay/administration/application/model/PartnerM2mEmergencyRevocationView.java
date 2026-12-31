package com.sixpay.administration.application.model;

/** No secret, JWT or provider administrative credential in API responses. */
public record PartnerM2mEmergencyRevocationView(String clientId, String partnerIdentifier,
                                                 boolean keycloakEnabled, boolean machineAssociationEnabled) { }
