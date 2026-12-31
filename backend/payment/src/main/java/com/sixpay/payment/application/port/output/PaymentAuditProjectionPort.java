package com.sixpay.payment.application.port.output;

import com.sixpay.payment.application.event.PaymentAuditFact;

/** Local delivery; never runs a Payment command. */
@FunctionalInterface
public interface PaymentAuditProjectionPort {
    void project(PaymentAuditFact fact);
}
