package com.sixpay.payment.infrastructure.persistence;

import com.sixpay.payment.domain.model.financial.FinancialAuthorizationContext;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.sixpay.payment.domain.model.*;
import com.sixpay.payment.domain.model.evidence.*;
import com.sixpay.payment.domain.policy.PostingInstructionIdentity;
import com.sixpay.payment.domain.policy.ReversalInstructionIdentity;
import com.sixpay.sharedkernel.domain.valueobject.Money;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Persistence-only representation of one complete immutable PaymentState.
 *
 * <p>This record is deliberately not a public integration contract. Its JSON
 * representation is stored input the {@code payments.state_payload} JSONB column
 * and may only be read through {@link PaymentPersistenceMapper}.</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record PaymentStateDocument(
        int schemaVersion,
        PaymentId paymentId,
        PublicPaymentReference publicPaymentReference,
        PaymentSource source,
        ExternalPaymentReference externalPaymentReference,
        ExternalSubscriptionReference externalSubscriptionReference,
        PaymentRequestIdentity requestIdentity,
        FinancialInstitutionCode financialInstitutionCode,
        DebtorAccountReference debtorAccountReference,
        Money requestedAmount,
        Boolean multiEntrySelected,
        FinancialAuthorizationContext financialAuthorization,
        TreasuryAllocationIntent treasuryAllocationIntent,
        EvidenceFingerprint allocationIntentFingerprint,
        PaymentInitiationContext initiationContext,
        CustomerConfirmationEvidence customerConfirmationEvidence,
        ConfirmationChallenge confirmationChallenge,
        PaymentStatus status,
        AuthorizationEvidenceSnapshot authorizationEvidence,
        SixpayAuthorizationDecisionSnapshot sixpayAuthorizationDecision,
        BankingVerificationSnapshot bankingVerificationEvidence,
        FundsControlSnapshot fundsControlEvidence,
        TreasuryAccountResolutionSnapshot treasuryResolutionEvidence,
        TreasuryAccountReference treasuryAccountReference,
        PostingInstructionIdentity postingInstruction,
        PaymentEventOutcomeSnapshot paymentEventOutcomeEvidence,
        BankPostingReference bankPostingReference,
        EndOfDayConfirmationSnapshot endOfDayConfirmationEvidence,
        ReversalInstructionIdentity reversalInstruction,
        ReversalAuthorizationEvidence reversalAuthorizationEvidence,
        ReversalSnapshot reversalEvidence,
        PaymentFailure failure,
        long businessVersion,
        Instant receivedAt,
        Instant updatedAt,
        Instant finalizedAt
) {

    static final int CURRENT_SCHEMA_VERSION = 8;

    PaymentStateDocument(
            int schemaVersion,
            PaymentId paymentId,
            PublicPaymentReference publicPaymentReference,
            PaymentSource source,
            ExternalPaymentReference externalPaymentReference,
            ExternalSubscriptionReference externalSubscriptionReference,
            PaymentRequestIdentity requestIdentity,
            FinancialInstitutionCode financialInstitutionCode,
            DebtorAccountReference debtorAccountReference,
            Money requestedAmount,
            TreasuryAllocationIntent treasuryAllocationIntent,
            EvidenceFingerprint allocationIntentFingerprint,
            PaymentInitiationContext initiationContext,
            CustomerConfirmationEvidence customerConfirmationEvidence,
            ConfirmationChallenge confirmationChallenge,
            PaymentStatus status,
            AuthorizationEvidenceSnapshot authorizationEvidence,
            SixpayAuthorizationDecisionSnapshot sixpayAuthorizationDecision,
            BankingVerificationSnapshot bankingVerificationEvidence,
            FundsControlSnapshot fundsControlEvidence,
            TreasuryAccountResolutionSnapshot treasuryResolutionEvidence,
            TreasuryAccountReference treasuryAccountReference,
            PostingInstructionIdentity postingInstruction,
            PaymentEventOutcomeSnapshot paymentEventOutcomeEvidence,
            BankPostingReference bankPostingReference,
            EndOfDayConfirmationSnapshot endOfDayConfirmationEvidence,
            ReversalInstructionIdentity reversalInstruction,
            ReversalAuthorizationEvidence reversalAuthorizationEvidence,
            ReversalSnapshot reversalEvidence,
            PaymentFailure failure,
            long businessVersion,
            Instant receivedAt,
            Instant updatedAt,
            Instant finalizedAt) {
        this(schemaVersion, paymentId, publicPaymentReference, source, externalPaymentReference, externalSubscriptionReference, requestIdentity, financialInstitutionCode, debtorAccountReference, requestedAmount, false, null, treasuryAllocationIntent, allocationIntentFingerprint, initiationContext, customerConfirmationEvidence, confirmationChallenge, status, authorizationEvidence, sixpayAuthorizationDecision, bankingVerificationEvidence, fundsControlEvidence, treasuryResolutionEvidence, treasuryAccountReference, postingInstruction, paymentEventOutcomeEvidence, bankPostingReference, endOfDayConfirmationEvidence, reversalInstruction, reversalAuthorizationEvidence, reversalEvidence, failure, businessVersion, receivedAt, updatedAt, finalizedAt);
    }


    /**
     * PostgreSQL TIMESTAMPTZ is microsecond-precision. Floor the receipt
     * boundary to avoid moving receipt after evidence at the same instant.
     * This is a write-time canonical representation, not a read tolerance.
     */
    static Instant sqlReceivedAt(Instant value) {
        return java.util.Objects.requireNonNull(value, "Received instant")
                .truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * Round the upper temporal bound upwards: evidence accepted at an instant
     * must not become later than updatedAt/finalizedAt when reconstituted.
     */
    static Instant sqlUpdatedOrFinalizedAt(Instant value) {
        if (value == null) {
            return null;
        }
        Instant micros = value.truncatedTo(ChronoUnit.MICROS);
        return micros.equals(value) ? micros : micros.plus(1, ChronoUnit.MICROS);
    }

    static PaymentStateDocument from(PaymentState state) {
        return new PaymentStateDocument(
                CURRENT_SCHEMA_VERSION,
                state.paymentId(),
                state.publicPaymentReference(),
                state.source(),
                state.externalPaymentReference(),
                state.externalSubscriptionReference(),
                state.requestIdentity(),
                state.optionalFinancialInstitutionCode().orElse(null),
                state.optionalDebtorAccountReference().orElse(null),
                state.requestedAmount(),
                state.multiEntrySelected(),
                state.financialAuthorization().orElse(null),
                state.treasuryAllocationIntent(),
                state.allocationIntentFingerprint(),
                state.initiationContext().orElse(null),
                state.customerConfirmationEvidence().orElse(null),
                state.confirmationChallenge().orElse(null),
                state.status(),
                state.authorizationEvidence().orElse(null),
                state.sixpayAuthorizationDecision().orElse(null),
                state.bankingVerificationEvidence().orElse(null),
                state.fundsControlEvidence().orElse(null),
                state.treasuryResolutionEvidence().orElse(null),
                state.treasuryAccountReference().orElse(null),
                state.postingInstruction().orElse(null),
                state.paymentEventOutcomeEvidence().orElse(null),
                state.bankPostingReference().orElse(null),
                state.endOfDayConfirmationEvidence().orElse(null),
                state.reversalInstruction().orElse(null),
                state.reversalAuthorizationEvidence().orElse(null),
                state.reversalEvidence().orElse(null),
                state.failure().orElse(null),
                state.businessVersion(),
                sqlReceivedAt(state.receivedAt()),
                sqlUpdatedOrFinalizedAt(state.updatedAt()),
                sqlUpdatedOrFinalizedAt(state.finalizedAt().orElse(null))
        );
    }

    private void validateSchemaCompatibility() {
        if (schemaVersion < 8 && (Boolean.TRUE.equals(multiEntrySelected) || financialAuthorization != null)) {
            throw new PaymentPersistenceException("Legacy Payment state cannot contain v2 authorization");
        }
        if (schemaVersion < 1
                || schemaVersion > CURRENT_SCHEMA_VERSION) {
            throw new PaymentPersistenceException(
                    "Unsupported Payment state schema version: "
                            + schemaVersion
            );
        }

        if (schemaVersion == 1
                && (initiationContext != null
                || customerConfirmationEvidence != null
                || confirmationChallenge != null)) {
            throw new PaymentPersistenceException(
                    "Legacy Payment state payload must not contain "
                            + "initiation, confirmation evidence or challenge"
            );
        }

        if (schemaVersion == 2
                && confirmationChallenge != null) {
            throw new PaymentPersistenceException(
                    "Payment state schema version 2 must not contain "
                            + "confirmation challenge state"
            );
        }

        if (schemaVersion < 5
                && sixpayAuthorizationDecision != null) {
            throw new PaymentPersistenceException(
                    "Payment state schema version "
                            + schemaVersion
                            + " must not contain a SIXPAY authorization decision"
            );
        }

        if (schemaVersion < 6
                && paymentEventOutcomeEvidence != null) {
            throw new PaymentPersistenceException(
                    "Payment state schema version "
                            + schemaVersion
                            + " must not contain atomic Payment event evidence"
            );
        }

        if (schemaVersion >= 4
                && bankingVerificationEvidence != null
                && bankingVerificationEvidence.outcome()
                        == BankingVerificationOutcome.VERIFIED
                && (bankingVerificationEvidence
                                .customerReferenceOptional()
                                .isEmpty()
                        || bankingVerificationEvidence
                                .accountReferenceOptional()
                                .isEmpty())) {
            throw new PaymentPersistenceException(
                    "Payment state schema version "
                            + schemaVersion
                            + " requires canonical banking customer/account "
                            + "references for VERIFIED banking evidence"
            );
        }

        if (schemaVersion >= 2
                && status == PaymentStatus.PENDING_CONFIRMATION
                && initiationContext == null) {
            throw new PaymentPersistenceException(
                    "Payment state schema version "
                            + schemaVersion
                            + " requires initiation context for "
                            + "PENDING_CONFIRMATION"
            );
        }

        /*
         * Schema v2 predates ConfirmationChallenge. Preserve its historical
         * representation exactly: any state beyond RECEIVED or
         * PENDING_CONFIRMATION requires CustomerConfirmationEvidence.
         */
        if (schemaVersion == 2
                && initiationContext != null
                && status != PaymentStatus.RECEIVED
                && status != PaymentStatus.PENDING_CONFIRMATION
                && customerConfirmationEvidence == null) {
            throw new PaymentPersistenceException(
                    "Payment state schema version 2 requires confirmation "
                            + "evidence after confirmation"
            );
        }

        /*
         * Starting with schema v3, ConfirmationChallenge is persisted and a
         * verified challenge is a valid replacement for the legacy
         * CustomerConfirmationEvidence. Banking verification may legitimately
         * be pending before customer confirmation.
         *
         * REJECTED and FAILED are intentionally excluded because both can be
         * reached before successful OTP confirmation.
         */
        if (schemaVersion >= 3
                && initiationContext != null
                && requiresVerifiedConfirmation(status)
                && customerConfirmationEvidence == null
                && !hasVerifiedConfirmationChallenge()) {
            throw new PaymentPersistenceException(
                    "Payment state schema version "
                            + schemaVersion
                            + " requires verified confirmation after "
                            + "confirmation"
            );
        }
    }

    private static boolean requiresVerifiedConfirmation(
            PaymentStatus status
    ) {
        return switch (status) {
            case AUTHORIZATION_CHECKING,
                    FUNDS_CONTROL_PENDING,
                    TREASURY_ACCOUNT_RESOLUTION_PENDING,
                    APPROVED_FOR_POSTING,
                    POSTING_PENDING,
                    POSTING_OUTCOME_UNKNOWN,
                    DEBIT_CONFIRMED,
                    POSTED_PENDING_TFJ,
                    REVERSAL_REQUIRED,
                    REVERSAL_PENDING,
                    REVERSAL_OUTCOME_UNKNOWN,
                    TREASURY_INTEGRATED,
                    REVERSED -> true;
            case RECEIVED,
                    BANKING_VERIFICATION_PENDING,
                    PENDING_CONFIRMATION,
                    REJECTED,
                    FAILED -> false;
        };
    }

    private boolean hasVerifiedConfirmationChallenge() {
        return confirmationChallenge != null
                && confirmationChallenge.status()
                        == ConfirmationChallengeStatus.VERIFIED
                && confirmationChallenge.verifiedAt() != null;
    }

    PaymentState toState() {
        validateSchemaCompatibility();

        return PaymentState.builder()
                .paymentId(paymentId)
                .publicPaymentReference(publicPaymentReference)
                .source(source)
                .externalPaymentReference(externalPaymentReference)
                .externalSubscriptionReference(
                        externalSubscriptionReference
                )
                .requestIdentity(requestIdentity)
                .financialInstitutionCode(financialInstitutionCode)
                .debtorAccountReference(debtorAccountReference)
                .requestedAmount(requestedAmount)
                .multiEntrySelected(Boolean.TRUE.equals(multiEntrySelected))
                .financialAuthorization(financialAuthorization)
                .treasuryAllocationIntent(treasuryAllocationIntent)
                .allocationIntentFingerprint(
                        allocationIntentFingerprint
                )
                .initiationContext(initiationContext)
                .customerConfirmationEvidence(
                        customerConfirmationEvidence
                )
                .confirmationChallenge(confirmationChallenge)
                .status(status)
                .authorizationEvidence(authorizationEvidence)
                .sixpayAuthorizationDecision(sixpayAuthorizationDecision)
                .bankingVerificationEvidence(
                        bankingVerificationEvidence
                )
                .fundsControlEvidence(fundsControlEvidence)
                .treasuryResolutionEvidence(
                        treasuryResolutionEvidence
                )
                .treasuryAccountReference(treasuryAccountReference)
                .postingInstruction(postingInstruction)
                .paymentEventOutcomeEvidence(
                        paymentEventOutcomeEvidence
                )
                .bankPostingReference(bankPostingReference)
                .endOfDayConfirmationEvidence(
                        endOfDayConfirmationEvidence
                )
                .reversalInstruction(reversalInstruction)
                .reversalAuthorizationEvidence(
                        reversalAuthorizationEvidence
                )
                .reversalEvidence(reversalEvidence)
                .failure(failure)
                .businessVersion(businessVersion)
                .receivedAt(receivedAt)
                .updatedAt(updatedAt)
                .finalizedAt(finalizedAt)
                .build();
    }
}
