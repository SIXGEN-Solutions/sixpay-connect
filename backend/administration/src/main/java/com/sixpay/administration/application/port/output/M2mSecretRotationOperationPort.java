package com.sixpay.administration.application.port.output;

/** Durable no-retry claim, one active rotation per client; completed history is retained. */
public interface M2mSecretRotationOperationPort {
    boolean reserve(String clientId, String partner, String correlationId, String actor);
    void transition(String clientId, String correlationId, String from, String to);
    Operation load(String clientId, String correlationId);
    record Operation(String clientId, String partnerIdentifier, String correlationId, String status) { }
}
