package com.sixpay.administration.application.model;

/** Non-sensitive projection of a Keycloak M2M client. */
public record KeycloakM2mClientView(String clientId, boolean enabled) { }
