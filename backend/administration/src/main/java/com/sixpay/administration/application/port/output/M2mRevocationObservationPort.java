package com.sixpay.administration.application.port.output;

import com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.Observation;

/** Diagnostic only: an observation must never be accepted as execution evidence. */
public interface M2mRevocationObservationPort {
    Observation observe(String clientId);
}
