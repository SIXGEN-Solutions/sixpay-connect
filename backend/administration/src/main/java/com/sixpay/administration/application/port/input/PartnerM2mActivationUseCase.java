package com.sixpay.administration.application.port.input;

import com.sixpay.administration.application.model.PartnerM2mActivationView;

public interface PartnerM2mActivationUseCase {
    PartnerM2mActivationView activate(String clientId, String partnerIdentifier, String correlationId);
}
