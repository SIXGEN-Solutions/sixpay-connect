package com.sixpay.administration.application.port.output;

import com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.Operation;
import com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.Page;
import java.util.Optional;
import java.util.UUID;

public interface M2mRevocationConsultationPort {
    record LocalFacts(Operation operation, boolean revocationReserved) {}
    Page list(String clientId, String partnerIdentifier, int page, int size);
    Optional<LocalFacts> find(UUID operationId);
}
