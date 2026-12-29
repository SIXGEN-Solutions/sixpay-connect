package com.sixpay.reporting.application.service;

import com.sixpay.reporting.application.port.input.ProjectPaymentAuditUseCase;
import com.sixpay.reporting.application.port.output.PaymentAuditProjectionWritePort;
import com.sixpay.reporting.application.query.PaymentAuditFact;
import com.sixpay.reporting.domain.model.AuditEvidenceCategory;
import com.sixpay.reporting.domain.model.TimelineResult;

import java.util.Objects;

public final class PaymentAuditProjectionService implements ProjectPaymentAuditUseCase {
    private final PaymentAuditProjectionWritePort writePort;

    public PaymentAuditProjectionService(PaymentAuditProjectionWritePort writePort) {
        this.writePort = Objects.requireNonNull(writePort);
    }

    @Override
    public void project(PaymentAuditFact fact) {
        Objects.requireNonNull(fact);
        var category = switch (fact.eventType()) {
            case "PaymentBankingVerificationRequested", "PaymentBankingVerificationRecorded",
                    "PaymentDebtorAccountResolved" -> AuditEvidenceCategory.BANKING_VERIFICATION;
            case "PaymentEndOfDayTrackingRequested", "PaymentEndOfDayConfirmationRecorded",
                    "PaymentTreasuryReconciliationRequired", "TreasuryIntegrationConfirmed" -> AuditEvidenceCategory.TFJ;
            case "PaymentReversalAuthorized", "PaymentReversalOutcomeLookupRequested",
                    "PaymentReversalOutcomeRecorded", "PaymentReversalOutcomeResolved", "PaymentReversalRequested",
                    "PaymentReversalRequired", "PaymentReversalResultAvailable", "PaymentReversed" -> AuditEvidenceCategory.REVERSAL;
            default -> AuditEvidenceCategory.DOMAIN;
        };
        var result = switch (fact.eventType()) {
            case "PaymentReceived", "PaymentFinancialAuthorizationFrozen", "PaymentReversed",
                    "TreasuryIntegrationConfirmed" -> TimelineResult.SUCCESS;
            case "PaymentRejected", "PaymentFailedWithoutFinancialEffect" -> TimelineResult.FAILURE;
            case "PaymentProcessingDeferred" -> TimelineResult.DEFERRED;
            case "PaymentEventOutcomeRecorded" -> switch (fact.paymentStatus()) {
                case "POSTED_PENDING_TFJ" -> TimelineResult.SUCCESS;
                case "FAILED" -> TimelineResult.FAILURE;
                default -> TimelineResult.UNKNOWN;
            };
            default -> TimelineResult.UNKNOWN;
        };
        writePort.append(fact, category, result);
    }
}
