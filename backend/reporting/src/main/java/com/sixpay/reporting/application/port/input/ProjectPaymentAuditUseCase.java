package com.sixpay.reporting.application.port.input;

import com.sixpay.reporting.application.query.PaymentAuditFact;

@FunctionalInterface
public interface ProjectPaymentAuditUseCase {
    void project(PaymentAuditFact fact);
}
