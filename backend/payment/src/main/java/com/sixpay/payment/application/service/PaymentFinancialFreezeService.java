package com.sixpay.payment.application.service;

import com.sixpay.payment.application.port.output.PaymentLookupPort;
import com.sixpay.payment.domain.model.*;
import com.sixpay.payment.domain.model.financial.*;
import com.sixpay.payment.domain.repository.PaymentFinancialSnapshotRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.Objects;

@Service
public class PaymentFinancialFreezeService {
    private final PaymentLookupPort lookup;
    private final PaymentFinancialSnapshotRepository snapshots;
    private final PaymentMutationCoordinator coordinator;

    public PaymentFinancialFreezeService(PaymentLookupPort lookup,
            PaymentFinancialSnapshotRepository snapshots, PaymentMutationCoordinator coordinator) {
        this.lookup = Objects.requireNonNull(lookup);
        this.snapshots = Objects.requireNonNull(snapshots);
        this.coordinator = Objects.requireNonNull(coordinator);
    }

    @Transactional(rollbackFor = Exception.class)
    public void freeze(PaymentId id, PaymentFinancialEventSnapshot snapshot,
            FinancialAuthorizationContext authorization, Instant at) {
        Payment current = lookup.findById(id).orElseThrow(() -> new PaymentNotFoundException(id));
        var state = current.toState();
        if (current.status() != PaymentStatus.PENDING_CONFIRMATION || !state.multiEntrySelected()) {
            throw new IllegalStateException("Payment is not eligible for financial freeze");
        }
        if (state.financialAuthorization().isPresent()) {
            state.financialAuthorization().orElseThrow().requirePayment(state,
                    snapshots.findByPaymentId(id).orElseThrow());
            return;
        }
        if (state.confirmationChallenge().isPresent()) throw new IllegalStateException("OTP already created");
        authorization.requirePayment(state, snapshot);
        snapshots.save(snapshot);
        var result = coordinator.mutate(id, payment -> payment.freezeFinancialAuthorization(authorization, at));
        if (!result.stateChanged()) throw new IllegalStateException("Concurrent financial freeze");
    }
}
