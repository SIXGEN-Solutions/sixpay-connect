package com.sixpay.administration.application.port.output;

import java.util.Optional;
import java.util.UUID;

/** Internal persistence contract. All writes require the application transaction. */
public interface M2mLifecycleCoordinationPort {
    enum Kind { PROVISIONING, ACTIVATION, ENTITLEMENTS, ROTATION, REVOCATION }
    enum State { RESERVED, IN_FLIGHT, UNRESOLVED, COMPLETED, RECOVERY_IN_FLIGHT }
    record Operation(UUID id, String client, String partner, String correlation,
                     String actor, Kind kind, State state, long version) {}
    record Client(String partner, boolean revocationReserved) {}
    Client lockOrCreate(String client, String partner);
    boolean insert(Operation operation);
    Optional<Operation> find(UUID id);
    Optional<Operation> find(String client, String correlation);
    boolean hasLegacyBlocker(String client);
    boolean hasUnfinishedOrdinary(String client);
    boolean reserveRevocation(String client);
    boolean transition(Operation expected, State next);
}
