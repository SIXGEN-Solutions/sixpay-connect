package com.sixpay.administration.application.port.output;

import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase.Command;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.Operation;
import java.util.Optional;

/** Trusted internal operational boundary, NOT a request assertion or a source by itself.
 * A qualified implementation must independently establish genuine human ADMIN session,
 * isolated local maintenance, stopped workers and exclusion of competing IAM mutations.
 * For reclaim it must diagnose the exact interrupted version. No permissive runtime implementation.
 */
public interface M2mRevocationOperationalEvidencePort {
    Optional<Lease> acquire(Command command, String recoveryActor);

    /** Hold exclusion throughout TX1, provider read and TX2 commit. The checks are local,
     * nonblocking and must not do network I/O. Closing must not throw or mutate IAM clients.
     * A lease must be exclusive, invocation-bound, and cannot be manufactured from request data.
     */
    interface Lease extends AutoCloseable {
        boolean confirmsBeforeClaim(Operation historical, boolean interruptedRecovery);
        boolean confirmsClaim(Operation claim);
        @Override void close();
    }
}
