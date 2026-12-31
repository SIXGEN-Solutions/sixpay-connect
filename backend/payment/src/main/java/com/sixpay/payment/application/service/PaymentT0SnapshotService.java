package com.sixpay.payment.application.service;

import com.sixpay.common.identifier.IdentifierGenerator;
import com.sixpay.payment.domain.model.Payment;
import com.sixpay.payment.domain.model.TreasuryAccountReference;
import com.sixpay.payment.application.port.output.banking.PaymentEventExecutionPort;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEventSnapshot;
import com.sixpay.payment.domain.repository.PaymentFinancialSnapshotRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Service
public final class PaymentT0SnapshotService {

    private final PaymentFinancialSnapshotRepository repository;

    public PaymentT0SnapshotService(
            PaymentFinancialSnapshotRepository repository,
            IdentifierGenerator<UUID> identifierGenerator
    ) {
        this.repository = Objects.requireNonNull(repository);
        Objects.requireNonNull(identifierGenerator);
    }

    public PaymentFinancialEventSnapshot getOrCreateFinalized(
            Payment payment, TreasuryAccountReference treasuryAccount, Instant createdAt
    ) {
        return getOrCreateFinalized(payment, treasuryAccount, createdAt, null);
    }

    public PaymentFinancialEventSnapshot getOrCreateFinalized(
            Payment payment, TreasuryAccountReference treasuryAccount, Instant createdAt,
            PaymentEventExecutionPort.PaymentEventMappingContext bankingContext
    ) {
        Objects.requireNonNull(payment, "Payment");
        Objects.requireNonNull(treasuryAccount, "Treasury account");
        Objects.requireNonNull(createdAt, "Created at");

        var snapshot = repository.findByPaymentId(payment.id()).orElseThrow(() ->
                new IllegalStateException("Authorized financial snapshot is missing; never regenerate it at T0"));
        var authorization = payment.toState().financialAuthorization().orElseThrow();
        authorization.requirePayment(payment.toState(), snapshot);
        if (!treasuryAccount.equals(authorization.treasury())) {
            throw new IllegalStateException("Treasury differs from frozen authorization");
        }
        return snapshot;
    }
}
