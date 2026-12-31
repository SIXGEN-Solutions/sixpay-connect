package com.sixpay.administration.application.port.input;

import com.sixpay.administration.application.model.PartnerM2mActivationView;

/** Maintenance-only, operator-confirmed finalization; never enables resources. */
public interface PartnerM2mRecoveryCompletionUseCase {
    PartnerM2mActivationView complete(String clientId, String partnerIdentifier,
            String correlationId, String expectedStatus, boolean priorWorkersStopped);
}
