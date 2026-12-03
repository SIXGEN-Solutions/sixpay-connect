package com.sixpay.administration.application.port.input;

import com.sixpay.administration.application.model.PartnerM2mProvisioningView;

/** Trusted in-process administrative use case; no public REST exposure. */
public interface PartnerM2mProvisioningUseCase {
    PartnerM2mProvisioningView provisionDisabled(
            String clientId, String partnerIdentifier, String correlationId);
}
