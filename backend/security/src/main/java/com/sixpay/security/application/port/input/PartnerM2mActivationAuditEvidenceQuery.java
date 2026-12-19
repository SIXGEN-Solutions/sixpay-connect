package com.sixpay.security.application.port.input;

/** Public Security capability: only read a narrowly scoped, committed activation audit. */
public interface PartnerM2mActivationAuditEvidenceQuery {
    boolean hasCommittedEnable(String clientId, String partnerIdentifier,
                               String correlationId, String originalActor);
}
