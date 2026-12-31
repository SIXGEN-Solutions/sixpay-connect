package com.sixpay.administration.application.model;

/** Secret-free administrative result. */
public record PartnerM2mSecretRotationView(String clientId, String partnerIdentifier,
                                            String correlationId, String status) { }
