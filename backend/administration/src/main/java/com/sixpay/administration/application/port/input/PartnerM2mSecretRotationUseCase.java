package com.sixpay.administration.application.port.input;

import com.sixpay.administration.application.model.PartnerM2mSecretRotationView;

public interface PartnerM2mSecretRotationUseCase {
    PartnerM2mSecretRotationView start(String clientId, String partnerIdentifier, String correlationId);
    PartnerM2mSecretRotationView finalizeRotation(String clientId, String partnerIdentifier, String correlationId);
}
