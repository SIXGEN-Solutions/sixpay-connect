package com.sixpay.administration.application.port.output;

/** A persistent one-row-per-machine operation log; no cross-module persistence access. */
public interface M2mActivationOperationPort {
    /** Reserves the unique machine/correlation pair; false means an existing pair. */
    boolean reserve(String clientId, String partnerIdentifier, String correlationId, String actor);
    Operation load(String clientId);
    /** Durable exclusive claim: false on conflict. No automatic claim timeout. */
    boolean claimRecovery(String clientId, String partnerIdentifier, String correlationId, String expectedStatus, String operatorActor);
    void transition(String clientId, String correlationId, String expected, String next);
    record Operation(String clientId, String partnerIdentifier, String correlationId, String actor, String status) { }
}
