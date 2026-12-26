package com.sixpay.payment.application.view;

import com.sixpay.payment.domain.model.ConfirmationChallengeStatus;
import com.sixpay.payment.domain.model.PaymentId;
import com.sixpay.payment.domain.model.PublicPaymentReference;
import com.sixpay.sharedkernel.domain.valueobject.Money;
import java.time.Instant;
import java.util.Objects;

/** Stable application result for the contracted InitiateDebit operation. */
public record InitiateDebitResult(
        PaymentId paymentId,
        PublicPaymentReference paymentReference,
        String endToEndId,
        Money totalAmount,
        Instant initiatedAt,
        InitiateDebitStatus status,
        PaymentConfirmationView confirmationChallenge,
        Money fees,
        Money netAmount
) {
    public InitiateDebitResult {
        paymentId = Objects.requireNonNull(paymentId, "Payment ID");
        paymentReference = Objects.requireNonNull(paymentReference, "Payment reference");
        if (endToEndId == null || endToEndId.isBlank()) throw new IllegalArgumentException("End-to-end ID must not be blank");
        endToEndId = endToEndId.trim();
        totalAmount = Objects.requireNonNull(totalAmount, "Total amount");
        initiatedAt = Objects.requireNonNull(initiatedAt, "Initiated instant");
        status = Objects.requireNonNull(status, "InitiateDebit status");
        confirmationChallenge = Objects.requireNonNull(confirmationChallenge, "Confirmation challenge");
        if ((fees == null) != (netAmount == null) || (fees != null
                && (fees.amount().signum() < 0 || !netAmount.isPositive() || !netAmount.add(fees).equals(totalAmount)))) {
            throw new IllegalArgumentException("Invalid frozen financial breakdown");
        }
        if (status != InitiateDebitStatus.AWAITING_OTP) throw new IllegalArgumentException("InitiateDebit result must be AWAITING_OTP");
        if (confirmationChallenge.status() != ConfirmationChallengeStatus.ACTIVE) throw new IllegalArgumentException("AWAITING_OTP requires an ACTIVE confirmation challenge");
        if (!paymentReference.equals(confirmationChallenge.paymentReference())) throw new IllegalArgumentException("Confirmation challenge must belong to the initiated Payment");
    }
    public InitiateDebitResult(PaymentId paymentId, PublicPaymentReference paymentReference, String endToEndId,
            Money totalAmount, Instant initiatedAt, InitiateDebitStatus status, PaymentConfirmationView challenge) {
        this(paymentId, paymentReference, endToEndId, totalAmount, initiatedAt, status, challenge, null, null);
    }

    public static InitiateDebitResult awaitingOtp(PaymentId paymentId, PublicPaymentReference paymentReference, String endToEndId, Money totalAmount, Instant initiatedAt, PaymentConfirmationView challenge) {
        return new InitiateDebitResult(paymentId, paymentReference, endToEndId, totalAmount, initiatedAt, InitiateDebitStatus.AWAITING_OTP, challenge);
    }
}
