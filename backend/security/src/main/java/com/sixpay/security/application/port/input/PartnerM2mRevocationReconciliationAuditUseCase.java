package com.sixpay.security.application.port.input;

import java.time.Instant;
import java.util.UUID;

/** Trusted in-process finalization only; requires the caller's write transaction.
 * The caller must establish genuine human session, quiescence and provider proof.
 * This port does not establish those external facts or complete Administration journals.
 */
public interface PartnerM2mRevocationReconciliationAuditUseCase {
    enum Confinement { ABSENT, DISABLED }

    record Evidence(String realm, Instant proofTime, UUID visibilityEvidenceReference,
                    UUID operationId, long claimVersion, Confinement confinement) {}

    void record(String client, String partner, String correlation, String originalActor, Evidence evidence);
}
