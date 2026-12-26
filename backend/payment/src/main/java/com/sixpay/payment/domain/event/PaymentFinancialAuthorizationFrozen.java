package com.sixpay.payment.domain.event;

import java.util.Objects;
import java.util.UUID;

/** Auditable freeze marker, without accounts, tariff or OTP secrets. */
public record PaymentFinancialAuthorizationFrozen(PaymentEventMetadata metadata,
        UUID snapshotId) implements PaymentDomainEvent {
    public PaymentFinancialAuthorizationFrozen {
        Objects.requireNonNull(metadata);
        Objects.requireNonNull(snapshotId);
    }
}
