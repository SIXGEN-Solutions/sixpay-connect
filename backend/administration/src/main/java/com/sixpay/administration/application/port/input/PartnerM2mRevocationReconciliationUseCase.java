package com.sixpay.administration.application.port.input;

/** Approved local-only command. No provider proof or diagnosis can be supplied by the requester. */
public interface PartnerM2mRevocationReconciliationUseCase {
    record Command(String clientId, String partnerIdentifier, String correlationId,
                   String expectedStatus, long expectedVersion, boolean priorWorkersStopped) {}
    enum ProviderConfinement { ABSENT, DISABLED }
    record Result(String clientId, String partnerIdentifier, String correlationId,
                  ProviderConfinement providerConfinement, boolean machineAssociationEnabled,
                  boolean emergencyRevoked, boolean revocationReserved, String revocationStatus,
                  String lifecycleStatus, long lifecycleVersion) {}
    Result reconcile(Command command);
}
