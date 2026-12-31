package com.sixpay.administration.application.port.input;

import com.sixpay.administration.application.model.PartnerM2mEmergencyRevocationView;

public interface PartnerM2mEmergencyRevocationUseCase {
    PartnerM2mEmergencyRevocationView revoke(String clientId, String partnerIdentifier, String correlationId);
}
