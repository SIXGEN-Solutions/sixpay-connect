package com.sixpay.security.application.port.input;

/** Security-owned read-only proof; no identity or provider mutation. */
public interface PartnerM2mRevocationAuditEvidenceQuery {
    boolean hasCommittedRevocation(String client, String partner, String correlation, String originalActor);
}
