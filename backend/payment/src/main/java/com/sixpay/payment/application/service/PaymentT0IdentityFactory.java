package com.sixpay.payment.application.service;

import com.sixpay.common.identifier.IdentifierGenerator;
import com.sixpay.payment.domain.model.Payment;
import com.sixpay.payment.domain.model.TreasuryAccountReference;
import com.sixpay.payment.domain.model.evidence.PostingIdempotencyKey;
import com.sixpay.payment.domain.model.evidence.PostingInstructionId;
import com.sixpay.payment.domain.policy.PostingInstructionIdentity;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.UUID;

@Component
public final class PaymentT0IdentityFactory {

    private final IdentifierGenerator<UUID> identifierGenerator;

    public PaymentT0IdentityFactory(
            IdentifierGenerator<UUID> identifierGenerator
    ) {
        this.identifierGenerator =
                Objects.requireNonNull(identifierGenerator);
    }

    public PostingInstructionIdentity create(
            Payment payment,
            TreasuryAccountReference treasuryAccount
    ) {
        Objects.requireNonNull(payment, "Payment");
        Objects.requireNonNull(treasuryAccount, "Treasury account");

        var state = payment.toState();
        var authorization = state.financialAuthorization().orElseThrow();
        if (!treasuryAccount.equals(authorization.treasury())) {
            throw new IllegalStateException("Treasury differs from frozen authorization");
        }
        UUID instructionUuid = identifierGenerator.generate();

        return new PostingInstructionIdentity(
                new PostingInstructionId(instructionUuid),
                new PostingIdempotencyKey("t0:" + instructionUuid),
                state.authorizedAmount(),
                state.debtorAccountReference().bindingFingerprint(),
                authorization.fingerprint()
        );
    }


}
