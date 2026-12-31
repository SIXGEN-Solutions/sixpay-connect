package com.sixpay.administration.application.port.output;

import java.util.Optional;

/** Administration-owned persistence extension; writes and locks require the caller transaction. */
public interface M2mRevocationRecoveryCoordinationPort extends M2mLifecycleCoordinationPort {
    record Revocation(String client, String partner, String correlation, String actor, String status) {}
    Optional<Client> lockExisting(String client);
    Optional<Revocation> lockRevocation(String client);
    boolean hasUnfinishedLegacyOrdinary(String client);
    /** Specialized journal CAS in the caller transaction; no autonomous commit. */
    boolean completeSpecializedRevocation(Operation expected);
}
