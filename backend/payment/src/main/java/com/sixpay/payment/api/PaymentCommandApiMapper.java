package com.sixpay.payment.api;

import com.sixpay.common.context.CorrelationId;
import com.sixpay.payment.api.request.InitiateDebitRequest;
import com.sixpay.payment.api.response.InitiateDebitResponse;
import com.sixpay.payment.api.response.PaymentMoneyResponse;
import com.sixpay.payment.application.command.InitiateDebitCommand;
import com.sixpay.payment.application.view.InitiateDebitResult;
import org.springframework.stereotype.Component;

import java.util.Objects;

/**
 * Maps the partner-facing API contract to the Payment application boundary.
 */
@Component
public final class PaymentCommandApiMapper {

    /**
     * Creates the application command while keeping authentication and
     * transport metadata outside the public request body.
     *
     * <p>{@code authenticatedPartnerLoginName}, the idempotency key and the
     * correlation ID come from trusted request processing components. The
     * command validates their relationship with the partner-provided data.</p>
     */
    public InitiateDebitCommand toCommand(
            InitiateDebitRequest request,
            String authenticatedPartnerLoginName,
            String resolvedPartnerIdentifier,
            String idempotencyKey,
            CorrelationId correlationId
    ) {
        Objects.requireNonNull(request, "InitiateDebit request");

        return new InitiateDebitCommand(
                request.loginName(),
                authenticatedPartnerLoginName,
                resolvedPartnerIdentifier,
                request.clientReference(),
                request.applicationId(),
                request.endToEndId(),
                request.totalAmount(),
                request.currency(),
                request.debtorRib(),
                request.debtorName(),
                request.claimType(),
                request.taxpayerIdentifier(),
                request.requestedExecutionAt(),
                java.util.List.of(),
                request.callbackUrl(),
                idempotencyKey,
                correlationId
        );
    }

    /**
     * Maps the stable application result to the partner contract.
     *
     * <p>Bank challenge fields remain {@code null} until an authoritative
     * core-banking response supplies them; SIXPAY does not synthesize bank
     * operation IDs, validity periods or QR data. Financial v2 fees are SIXPAY-owned.</p>
     */
    public InitiateDebitResponse toResponse(
            InitiateDebitResult result
    ) {
        Objects.requireNonNull(result, "InitiateDebit result");

        return new InitiateDebitResponse(
                "200",
                "Payment order initiated successfully",
                "Success",
                result.paymentReference().value(),
                result.endToEndId(),
                null,
                money(result.totalAmount()),
                result.fees() == null ? null : money(result.fees()),
                result.netAmount() == null ? null : money(result.netAmount()),
                result.initiatedAt(),
                null,
                null,
                null,
                result.status().name(),
                "Awaiting customer confirmation via OTP/SMS"
        );
    }

    private static PaymentMoneyResponse money(
            com.sixpay.sharedkernel.domain.valueobject.Money money
    ) {
        return new PaymentMoneyResponse(
                money.amount(),
                money.currency().getCurrencyCode()
        );
    }
}
