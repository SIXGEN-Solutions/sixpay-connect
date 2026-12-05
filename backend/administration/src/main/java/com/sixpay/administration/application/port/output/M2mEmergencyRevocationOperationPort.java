package com.sixpay.administration.application.port.output;

/** The claim is durable: no automatic expiration or replay after an uncertain provider outcome. */
public interface M2mEmergencyRevocationOperationPort {
    boolean reserve(String clientId, String partnerIdentifier, String correlationId, String actor);
    void transition(String clientId, String correlationId, String expected, String next);
    boolean isReserved(String clientId);
}
