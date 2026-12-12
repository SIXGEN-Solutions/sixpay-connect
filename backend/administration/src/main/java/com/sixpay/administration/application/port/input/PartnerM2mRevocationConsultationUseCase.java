package com.sixpay.administration.application.port.input;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Read-only administration projection; observations are not execution proof. */
public interface PartnerM2mRevocationConsultationUseCase {
    record Operation(UUID operationId, String clientId, String partnerIdentifier,
                     String correlationId, String revocationStatus, String lifecycleStatus,
                     long lifecycleVersion) {}
    record Page(List<Operation> items, int page, int size, long totalElements, int totalPages) {}
    enum Observation { ABSENT, DISABLED, ACTIVE, UNKNOWN }
    record Diagnostic(Operation operation, boolean machineAssociationEnabled,
                      boolean emergencyRevoked, boolean revocationReserved,
                      Observation providerObservation, boolean canReconcile) {}
    Page list(String clientId, String partnerIdentifier, int page, int size);
    Optional<Diagnostic> diagnose(UUID operationId);
}
