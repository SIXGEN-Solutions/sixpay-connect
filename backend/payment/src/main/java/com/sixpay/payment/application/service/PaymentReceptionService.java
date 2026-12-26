package com.sixpay.payment.application.service;

import com.sixpay.payment.configuration.PaymentFinancialProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import com.sixpay.payment.application.port.output.PaymentLookupPort;
import com.sixpay.payment.domain.model.NewPaymentIntent;
import com.sixpay.payment.domain.model.Payment;
import com.sixpay.payment.domain.model.PaymentId;
import com.sixpay.payment.domain.model.PublicPaymentReference;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Objects;

/**
 * Creates and durably persists the Payment aggregate in {@code RECEIVED}.
 *
 * <p>The external payment reference is checked before creation for a clearer
 * application error; the database unique constraint remains the final guard
 * against concurrent duplicates.</p>
 */
@Service
public class PaymentReceptionService {

    private final PaymentLookupPort paymentLookupPort;
    private final PaymentMutationCoordinator coordinator;
    private final PaymentFinancialProperties financialProperties;

    public PaymentReceptionService(
            PaymentLookupPort paymentLookupPort,
            PaymentMutationCoordinator coordinator
    ) {
        this(paymentLookupPort, coordinator, new PaymentFinancialProperties(false));
    }

    @Autowired
    public PaymentReceptionService(PaymentLookupPort paymentLookupPort,
            PaymentMutationCoordinator coordinator, ObjectProvider<PaymentFinancialProperties> financialProperties) {
        this(paymentLookupPort, coordinator, financialProperties.getIfAvailable(() -> new PaymentFinancialProperties(false)));
    }

    private PaymentReceptionService(PaymentLookupPort paymentLookupPort,
            PaymentMutationCoordinator coordinator, PaymentFinancialProperties financialProperties) {
        this.financialProperties = Objects.requireNonNull(financialProperties);
        this.paymentLookupPort = Objects.requireNonNull(
                paymentLookupPort,
                "Payment lookup port"
        );
        this.coordinator = Objects.requireNonNull(
                coordinator,
                "Payment mutation coordinator"
        );
    }

    /** Existing durable initiation, used to resume the original Payment. */
    public java.util.Optional<Payment> findExisting(String partnerIdentifier,
            String externalReference) {
        return paymentLookupPort.findByPartnerIdentifierAndExternalPaymentReference(
                partnerIdentifier,
                com.sixpay.payment.domain.model.ExternalPaymentReference.of(externalReference));
    }

    /**
     * Creates a Payment, records reception and confirmation-request domain
     * events, then persists the aggregate, audit trail and outbox atomically.
     */
    public PaymentWorkflowResult receive(
            PaymentId paymentId,
            PublicPaymentReference publicPaymentReference,
            NewPaymentIntent intent,
            Instant receivedAt
    ) {
        Objects.requireNonNull(paymentId, "Payment ID");
        Objects.requireNonNull(
                publicPaymentReference,
                "Public Payment reference"
        );
        Objects.requireNonNull(intent, "New Payment intent");
        Objects.requireNonNull(receivedAt, "Received instant");

        String partnerIdentifier =
                intent.initiationContext() == null
                        ? null
                        : intent.initiationContext().applicationId();

        boolean alreadyExists =
                partnerIdentifier == null
                        ? paymentLookupPort
                                .existsBySourceAndExternalPaymentReference(
                                        intent.source(),
                                        intent.externalPaymentReference()
                                )
                        : paymentLookupPort
                                .existsByPartnerIdentifierAndExternalPaymentReference(
                                        partnerIdentifier,
                                        intent.externalPaymentReference()
                                );

        if (alreadyExists) {
            throw new IllegalStateException(
                    "Payment already exists for Partner/external reference"
            );
        }

        Payment payment = Payment.receive(
                paymentId,
                publicPaymentReference,
                intent, intent.initiationContext(),
                receivedAt, financialProperties.multiEntryEnabled()
        );

        return coordinator.persistNew(payment);
    }
}
