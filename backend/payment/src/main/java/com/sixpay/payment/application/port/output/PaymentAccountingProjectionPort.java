package com.sixpay.payment.application.port.output;

import com.sixpay.payment.application.event.PaymentT0AccountingFact;

/** Local intermodule delivery of the approved immutable T0 fact. */
@FunctionalInterface
public interface PaymentAccountingProjectionPort {
    default boolean available() { return true; }
    void project(PaymentT0AccountingFact fact);
}
