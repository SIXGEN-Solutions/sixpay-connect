package com.sixpay.payment.infrastructure.banking.amplitude.posting;

import com.sixpay.payment.domain.model.financial.PaymentFinancialEventSnapshot;
import com.sixpay.payment.application.port.output.banking.PaymentEventExecutionPort;
import com.sixpay.payment.domain.model.FailureCode;
import com.sixpay.payment.domain.model.evidence.EvidenceCheckResult;
import com.sixpay.payment.domain.model.evidence.FundsControlCheckType;
import com.sixpay.payment.domain.model.evidence.PaymentEventOutcome;
import com.sixpay.payment.infrastructure.banking.amplitude.posting.client.AmplitudePaymentEventClient;
import com.sixpay.payment.infrastructure.banking.amplitude.posting.client.RestAmplitudePaymentEventClient;
import com.sixpay.payment.infrastructure.banking.amplitude.posting.dto.AmplitudePaymentEventResult;
import com.sixpay.payment.infrastructure.banking.amplitude.posting.error.AmplitudePaymentEventOutcomeUnknownException;
import com.sixpay.payment.infrastructure.banking.amplitude.posting.mapper.AmplitudePaymentEventMapper;
import com.sixpay.payment.infrastructure.banking.amplitude.posting.mapper.AmplitudePaymentEventMappingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.Objects;

public final class AmplitudePaymentEventAdapter
        implements PaymentEventExecutionPort {

    private static final Logger logger = LoggerFactory.getLogger(AmplitudePaymentEventAdapter.class);

    private static final String PAYMENT_NATURE = "VIRPAY";

    private final AmplitudePaymentEventClient client;
    private final AmplitudePaymentEventMapper mapper;

    public AmplitudePaymentEventAdapter(
            AmplitudePaymentEventClient client,
            AmplitudePaymentEventMapper mapper
    ) {
        this.client = Objects.requireNonNull(client, "Amplitude Payment event client");
        this.mapper = Objects.requireNonNull(mapper, "Amplitude Payment event mapper");
    }

    @Override
    public PaymentEventExecutionResult execute(
            PaymentEventExecutionCommand command
    ) {
        Objects.requireNonNull(command, "Payment event execution command");

        PaymentEventMappingContext context = command.mappingContext();

        var mapping = new AmplitudePaymentEventMappingContext(context.operationCode(),
                PAYMENT_NATURE, context.technicalUser(), context.requestedAt());
        var request = PaymentFinancialEventSnapshot.MULTI_ENTRY_VERSION.equals(command.snapshot().snapshotVersion())
                ? mapper.toV2Request(command.snapshot(), mapping, context.bankCurrency())
                : mapper.toRequest(command.snapshot(), mapping);
        try {
            AmplitudePaymentEventResult providerResult =
                    client.execute(
                            request,
                            command.context().correlationId().value(),
                            command.context().financialInstitutionCode().value(),
                            command.idempotencyKey().value()
                    );

            logger.debug("Payment event execution result: {}", providerResult.toString());
            return toApplicationResult(providerResult);
        } catch (AmplitudePaymentEventOutcomeUnknownException exception) {
            throw new PaymentEventOutcomeUnknownException(
                    exception.getMessage(),
                    exception
            );
        }
    }

    static PaymentEventExecutionResult toApplicationResult(
            AmplitudePaymentEventResult result
    ) {
        Objects.requireNonNull(result, "Amplitude Payment event result");

        return new PaymentEventExecutionResult(
                result.paymentReference(),
                PaymentEventOutcome.valueOf(
                        requireText(result.outcome(), "Payment event outcome")
                                .toUpperCase(Locale.ROOT)
                ),
                Objects.requireNonNull(result.checks(), "Payment execution checks")
                        .stream()
                        .map(check ->
                                new PaymentEventExecutionCheck(
                                        FundsControlCheckType.valueOf(
                                                requireText(
                                                        check.type(),
                                                        "Execution check type"
                                                )
                                        ),
                                        EvidenceCheckResult.valueOf(
                                                requireText(
                                                        check.result(),
                                                        "Execution check result"
                                                )
                                        ),
                                        check.reasonCode() == null
                                                ? null
                                                : FailureCode.of(check.reasonCode())
                                )
                        )
                        .toList(),
                result.bankReference(),
                result.reasonCode() == null
                        ? null
                        : FailureCode.of(result.reasonCode()),
                result.observedAt(),
                result.accountingDate()
        );
    }

    private static String requireText(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(label + " is required");
        }
        return value.strip();
    }
}
