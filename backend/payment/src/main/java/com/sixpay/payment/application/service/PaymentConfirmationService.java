package com.sixpay.payment.application.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import com.sixpay.payment.domain.model.financial.FinancialAuthorizationContext;
import com.sixpay.payment.application.command.CreatePaymentConfirmationCommand;
import com.sixpay.payment.application.command.ResendPaymentConfirmationCommand;
import com.sixpay.payment.application.command.VerifyPaymentConfirmationCommand;
import com.sixpay.payment.application.exception.PaymentConfirmationStateConflictException;
import com.sixpay.payment.application.confirmation.PaymentConfirmationChallengeFactory;
import com.sixpay.payment.application.port.input.CreatePaymentConfirmationUseCase;
import com.sixpay.payment.application.port.input.ReadPaymentConfirmationUseCase;
import com.sixpay.payment.application.port.input.ResendPaymentConfirmationUseCase;
import com.sixpay.payment.application.port.input.VerifyPaymentConfirmationUseCase;
import com.sixpay.payment.application.port.output.PaymentLookupPort;
import com.sixpay.payment.application.port.output.banking.BankingIdempotencyKey;
import com.sixpay.payment.application.port.output.banking.BankingRequestContext;
import com.sixpay.payment.application.port.output.banking.PaymentConfirmationBankResult;
import com.sixpay.payment.application.port.output.banking.PaymentConfirmationGateway;
import com.sixpay.payment.application.port.output.idempotency.PaymentConfirmationIdempotencyPort;
import com.sixpay.payment.application.port.output.idempotency.PaymentConfirmationIdempotencyResult;
import com.sixpay.payment.application.query.ReadPaymentConfirmationQuery;
import com.sixpay.payment.application.view.PaymentConfirmationView;
import com.sixpay.payment.domain.model.ConfirmationChallenge;
import com.sixpay.payment.domain.model.Payment;
import com.sixpay.payment.domain.model.PaymentStatus;
import com.sixpay.payment.domain.model.PublicPaymentReference;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.security.access.AccessDeniedException;
import com.sixpay.common.time.TimeProvider;

import java.time.Instant;
import java.util.Objects;

/**
 * Application orchestration for Payment-confirmation operations.
 */
@Service
@ConditionalOnProperty(
        prefix = "sixpay.payment.banking.amplitude.confirmation",
        name = "enabled",
        havingValue = "true"
)
public class PaymentConfirmationService
        implements CreatePaymentConfirmationUseCase,
        ReadPaymentConfirmationUseCase,
        VerifyPaymentConfirmationUseCase,
        ResendPaymentConfirmationUseCase {
    private final PaymentLookupPort paymentLookupPort;
    private final PaymentAuthorizationService authorizationService;
    private final PaymentConfirmationGateway confirmationGateway;
    private final PaymentConfirmationIdempotencyPort idempotencyPort;
    private final PaymentConfirmationPartnerAccessGuard confirmationAccessGuard;
    private final ObjectProvider<PaymentFinancialPreparationService> financialPreparation;

    public PaymentConfirmationService(
            PaymentLookupPort paymentLookupPort,
            PaymentAuthorizationService authorizationService,
            PaymentConfirmationGateway confirmationGateway,
            PaymentConfirmationIdempotencyPort idempotencyPort,
            PaymentConfirmationPartnerAccessGuard confirmationAccessGuard
    ) {
        this(paymentLookupPort, authorizationService, confirmationGateway, idempotencyPort, confirmationAccessGuard, null);
    }

    @Autowired
    public PaymentConfirmationService(PaymentLookupPort paymentLookupPort,
            PaymentAuthorizationService authorizationService, PaymentConfirmationGateway confirmationGateway,
            PaymentConfirmationIdempotencyPort idempotencyPort, PaymentConfirmationPartnerAccessGuard confirmationAccessGuard,
            ObjectProvider<PaymentFinancialPreparationService> financialPreparation) {
        this.financialPreparation = financialPreparation;
        this.paymentLookupPort = Objects.requireNonNull(
                paymentLookupPort,
                "Payment lookup port"
        );
        this.authorizationService = Objects.requireNonNull(
                authorizationService,
                "Payment authorization service"
        );
        this.confirmationGateway = Objects.requireNonNull(
                confirmationGateway,
                "Payment confirmation gateway"
        );
        this.idempotencyPort = Objects.requireNonNull(
                idempotencyPort,
                "Payment confirmation idempotency port"
        );
        this.confirmationAccessGuard = Objects.requireNonNull(
                confirmationAccessGuard, "Payment confirmation access guard");
    }

    private PaymentFinancialPreparationService preparation() {
        return Objects.requireNonNull(financialPreparation, "Financial preparation bridge").getObject();
    }

    public java.util.Optional<FinancialAuthorizationContext> financialAuthorization(PublicPaymentReference reference) {
        return requirePayment(reference).toState().financialAuthorization();
    }

    private void requireInitiatingMachine(PublicPaymentReference reference) {
        if (!confirmationAccessGuard.isAllowed(reference.value())) {
            throw new AccessDeniedException("Payment confirmation access denied");
        }
    }

    private static void requirePendingConfirmation(Payment payment) {
        if (payment.status() != PaymentStatus.PENDING_CONFIRMATION) {
            throw new IllegalStateException(
                    "Payment confirmation operation requires "
                            + "PENDING_CONFIRMATION"
            );
        }
    }

    private static ConfirmationChallenge requireCurrentChallenge(
            Payment payment
    ) {
        return payment.toState()
                .confirmationChallenge()
                .orElseThrow(() -> new IllegalStateException(
                        "Payment has no current confirmation challenge"
                ));
    }

    private static BankingRequestContext bankingContext(
            Payment payment,
            com.sixpay.common.context.CorrelationId correlationId
    ) {
        return new BankingRequestContext(
                correlationId,
                payment.toState().financialInstitutionCode()
        );
    }

    private static BankingIdempotencyKey bankingIdempotencyKey(
            String value
    ) {
        return new BankingIdempotencyKey(value);
    }

    @Override
    public PaymentConfirmationView create(
            CreatePaymentConfirmationCommand command
    ) {
        return createBefore(command, Instant.MAX, Instant::now);
    }

    public PaymentConfirmationView createBefore(
            CreatePaymentConfirmationCommand command,
            Instant deadlineAt,
            TimeProvider timeProvider
    ) {
        Objects.requireNonNull(command, "Create confirmation command");
        Objects.requireNonNull(deadlineAt, "Confirmation deadline");
        Objects.requireNonNull(timeProvider, "Time provider");
        if (!Instant.MAX.equals(deadlineAt)
                && !timeProvider.now().isBefore(deadlineAt)) {
            throw new IllegalStateException(
                    "Payment initiation deadline exceeded before OTP creation"
            );
        }
        Payment loaded = requirePayment(command.paymentReference());
        requirePendingConfirmation(loaded);
        Payment payment = loaded.toState().multiEntrySelected()
                ? preparation().prepare(loaded, command.correlationId(), deadlineAt) : loaded;
        requirePendingConfirmation(payment);

        ConfirmationChallenge existingChallenge = payment.toState()
                .confirmationChallenge()
                .filter(ConfirmationChallenge::active)
                .orElse(null);

        if (existingChallenge != null) {
            return PaymentConfirmationView.fromExisting(
                    payment.publicPaymentReference(),
                    existingChallenge
            );
        }

        BankingRequestContext context = bankingContext(
                payment,
                command.correlationId()
        );
        BankingIdempotencyKey bankKey =
                bankingIdempotencyKey(
                        command.idempotencyKey().value()
                );
        PaymentConfirmationIdempotencyResult idempotencyResult =
                idempotencyPort.executeCreate(
                        payment.id(),
                        payment.publicPaymentReference(),
                        command.idempotencyKey(),
                        () -> {
                            if (!Instant.MAX.equals(deadlineAt)
                                    && !timeProvider.now().isBefore(deadlineAt)) {
                                throw new IllegalStateException(
                                        "Payment initiation deadline exceeded before OTP creation"
                                );
                            }
                            return confirmationGateway.create(
                                    new PaymentConfirmationGateway.CreateRequest(
                                            payment,
                                            context,
                                            bankKey
                                    )
                            );
                        },
                        () -> confirmationGateway.recover(
                                new PaymentConfirmationGateway.RecoveryRequest(
                                        context,
                                        bankKey
                                )
                        )
                );
        PaymentConfirmationBankResult result =
                idempotencyResult.result();

        ConfirmationChallenge createdChallenge =
                PaymentConfirmationChallengeFactory.fromBankResult(
                        result,
                        PaymentConfirmationChallengeFactory.requireBinding(payment)
                );
        authorizationService.attachConfirmationChallenge(
                payment.id(),
                createdChallenge,
                PaymentConfirmationChallengeFactory.observationInstant(payment, result)
        );

        return PaymentConfirmationView.from(
                payment.publicPaymentReference(),
                result,
                idempotencyResult.replayed()
        );
    }

    /** Recover an interrupted initiation without ever making a new create POST. */
    public PaymentConfirmationView recoverInitiation(CreatePaymentConfirmationCommand command) {
        Objects.requireNonNull(command);
        Payment payment = requirePayment(command.paymentReference());
        requirePendingConfirmation(payment);
        if (payment.toState().multiEntrySelected()) preparation().requireFrozen(payment);
        ConfirmationChallenge existing = payment.toState().confirmationChallenge()
                .filter(ConfirmationChallenge::active).orElse(null);
        if (existing != null) return PaymentConfirmationView.fromExisting(
                payment.publicPaymentReference(), existing);
        BankingRequestContext context = bankingContext(payment, command.correlationId());
        BankingIdempotencyKey bankKey = bankingIdempotencyKey(command.idempotencyKey().value());
        PaymentConfirmationIdempotencyResult recovered = idempotencyPort.executeCreate(
                payment.id(), payment.publicPaymentReference(), command.idempotencyKey(),
                () -> { throw new IllegalStateException(
                        "Recovery cannot issue a new bank challenge POST"); },
                () -> confirmationGateway.recover(
                        new PaymentConfirmationGateway.RecoveryRequest(context, bankKey)));
        PaymentConfirmationBankResult result = recovered.result();
        ConfirmationChallenge challenge = PaymentConfirmationChallengeFactory.fromBankResult(
                result, PaymentConfirmationChallengeFactory.requireBinding(payment));
        authorizationService.attachConfirmationChallenge(payment.id(), challenge,
                PaymentConfirmationChallengeFactory.observationInstant(payment, result));
        return PaymentConfirmationView.from(payment.publicPaymentReference(),
                result, recovered.replayed());
    }

    @Override
    public PaymentConfirmationView read(
            ReadPaymentConfirmationQuery query
    ) {
        Objects.requireNonNull(query, "Read confirmation query");
        requireInitiatingMachine(query.paymentReference());
        Payment payment = requirePayment(query.paymentReference());
        ConfirmationChallenge challenge =
                requireCurrentChallenge(payment);
        PaymentConfirmationBankResult result =
                confirmationGateway.lookup(
                        new PaymentConfirmationGateway.LookupRequest(
                                payment.id(),
                                payment.publicPaymentReference(),
                                challenge.challengeReference(),
                                bankingContext(
                                        payment,
                                        query.correlationId()
                                )
                        )
                );
        return PaymentConfirmationView.from(
                payment.publicPaymentReference(),
                result
        );
    }

    @Override
    public PaymentConfirmationView verify(
            VerifyPaymentConfirmationCommand command
    ) {
        Objects.requireNonNull(command, "Verify confirmation command");
        requireInitiatingMachine(command.paymentReference());
        Payment payment = requirePayment(command.paymentReference());
        if (payment.status() != PaymentStatus.PENDING_CONFIRMATION) {
            throw new PaymentConfirmationStateConflictException();
        }
        ConfirmationChallenge challenge =
                requireCurrentChallenge(payment);
        char[] otp = command.otp();
        try {
            BankingRequestContext context =
                    bankingContext(
                            payment,
                            command.correlationId()
                    );
            BankingIdempotencyKey bankKey =
                    bankingIdempotencyKey(
                            command.idempotencyKey().value()
                    );
            PaymentConfirmationIdempotencyResult idempotencyResult =
                    idempotencyPort.executeVerify(
                            payment.id(),
                            payment.publicPaymentReference(),
                            command.idempotencyKey(),
                            otp,
                            () -> confirmationGateway.verify(
                                    new PaymentConfirmationGateway.VerifyRequest(
                                            payment.id(),
                                            payment.publicPaymentReference(),
                                            challenge.challengeReference(),
                                            context,
                                            bankKey,
                                            otp
                                    )
                            )
                    );
            PaymentConfirmationBankResult result =
                    idempotencyResult.result();

            if (result.status()
                    == com.sixpay.payment.domain.model
                    .ConfirmationChallengeStatus.VERIFIED) {
                if (!challenge.challengeReference().equals(result.challengeReference())) {
                    throw new IllegalStateException(
                            "Bank-verified challenge does not match current Payment challenge"
                    );
                }
                java.time.Instant verifiedAt =
                        result.optionalVerifiedAt().orElseThrow(
                                () -> new IllegalStateException(
                                        "VERIFIED confirmation requires verifiedAt"
                                )
                        );

                ConfirmationChallenge verifiedChallenge =
                        new ConfirmationChallenge(
                                result.challengeReference(),
                                challenge.binding(),
                                result.status(),
                                result.businessCode(),
                                result.deliveryChannel(),
                                result.sentAt(),
                                result.expiresAt(),
                                verifiedAt
                        );

                authorizationService.startAuthorization(
                        payment.id(),
                        verifiedChallenge
                );
            }
            return PaymentConfirmationView.from(
                    payment.publicPaymentReference(),
                    result,
                    idempotencyResult.replayed()
            );
        } finally {
            java.util.Arrays.fill(otp, '\0');
        }
    }

    @Override
    public PaymentConfirmationView resend(
            ResendPaymentConfirmationCommand command
    ) {
        Objects.requireNonNull(command, "Resend confirmation command");
        requireInitiatingMachine(command.paymentReference());
        Payment payment = requirePayment(command.paymentReference());
        requirePendingConfirmation(payment);
        ConfirmationChallenge challenge =
                requireCurrentChallenge(payment);
        BankingRequestContext context =
                bankingContext(
                        payment,
                        command.correlationId()
                );
        BankingIdempotencyKey bankKey =
                bankingIdempotencyKey(
                        command.idempotencyKey().value()
                );
        PaymentConfirmationIdempotencyResult idempotencyResult =
                idempotencyPort.executeReplace(
                        payment.id(),
                        payment.publicPaymentReference(),
                        challenge.challengeReference(),
                        command.idempotencyKey(),
                        () -> confirmationGateway.replace(
                                new PaymentConfirmationGateway.ReplaceRequest(
                                        payment.id(),
                                        payment.publicPaymentReference(),
                                        challenge.challengeReference(),
                                        context,
                                        bankKey
                                )
                        ),
                        () -> confirmationGateway.recover(
                                new PaymentConfirmationGateway.RecoveryRequest(
                                        context,
                                        bankKey
                                )
                        )
                );
        PaymentConfirmationBankResult result =
                idempotencyResult.result();

        ConfirmationChallenge replacementChallenge =
                PaymentConfirmationChallengeFactory.fromBankResult(
                        result,
                        challenge.binding()
                );
        authorizationService.attachConfirmationChallenge(
                payment.id(),
                replacementChallenge,
                PaymentConfirmationChallengeFactory.observationInstant(payment, result)
        );

        return PaymentConfirmationView.from(
                payment.publicPaymentReference(),
                result,
                idempotencyResult.replayed()
        );
    }

    private Payment requirePayment(
            PublicPaymentReference paymentReference
    ) {
        return paymentLookupPort
                .findByPublicPaymentReference(paymentReference)
                .orElseThrow(() -> new IllegalStateException(
                        "Payment not found: " + paymentReference
                ));
    }
}
