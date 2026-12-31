package com.sixpay.security.application.port.output;

/** Security persistence boundary. A locking read requires a writable transaction. */
public interface PartnerM2mRevocationEvidencePort {
    boolean hasEvidence(String client, String partner, String correlation, String originalActor);
    boolean lockAndVerify(String client, String partner, String correlation, String originalActor);
}
