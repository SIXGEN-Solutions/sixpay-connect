package com.sixpay.reporting.application.port.output;

import com.sixpay.reporting.application.query.PaymentAuditFact;
import com.sixpay.reporting.domain.model.AuditEvidenceCategory;
import com.sixpay.reporting.domain.model.TimelineResult;

@FunctionalInterface
public interface PaymentAuditProjectionWritePort {
    void append(PaymentAuditFact fact, AuditEvidenceCategory category, TimelineResult result);
}
