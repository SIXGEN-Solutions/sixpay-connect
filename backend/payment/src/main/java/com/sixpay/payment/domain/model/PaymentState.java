package com.sixpay.payment.domain.model;

import com.sixpay.payment.domain.model.financial.FinancialAuthorizationContext;
import com.sixpay.payment.domain.model.evidence.*;
import com.sixpay.payment.domain.policy.PostingInstructionIdentity;
import com.sixpay.payment.domain.policy.ReversalInstructionIdentity;
import com.sixpay.sharedkernel.domain.valueobject.Money;
import com.sixpay.sharedkernel.domain.valueobject.ValueObject;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable complete state used for atomic Payment mutation and reconstitution.
 *
 * <p>Pending domain events are deliberately excluded from persisted state.</p>
 */
public final class PaymentState implements ValueObject {

    private final PaymentId paymentId;
    private final PublicPaymentReference publicPaymentReference;
    private final PaymentSource source;
    private final ExternalPaymentReference externalPaymentReference;
    private final ExternalSubscriptionReference externalSubscriptionReference;
    private final PaymentRequestIdentity requestIdentity;
    private final FinancialInstitutionCode financialInstitutionCode;
    private final DebtorAccountReference debtorAccountReference;
    private final Money requestedAmount;
    private final boolean multiEntrySelected;
    private final FinancialAuthorizationContext financialAuthorization;
    private final TreasuryAllocationIntent treasuryAllocationIntent;
    private final EvidenceFingerprint allocationIntentFingerprint;
    private final PaymentInitiationContext initiationContext;
    private final CustomerConfirmationEvidence customerConfirmationEvidence;
    private final ConfirmationChallenge confirmationChallenge;
    private final PaymentStatus status;
    private final AuthorizationEvidenceSnapshot authorizationEvidence;
    private final SixpayAuthorizationDecisionSnapshot sixpayAuthorizationDecision;
    private final BankingVerificationSnapshot bankingVerificationEvidence;
    private final FundsControlSnapshot fundsControlEvidence;
    private final TreasuryAccountResolutionSnapshot treasuryResolutionEvidence;
    private final TreasuryAccountReference treasuryAccountReference;
    private final PostingInstructionIdentity postingInstruction;
    private final PaymentEventOutcomeSnapshot paymentEventOutcomeEvidence;
    private final BankPostingReference bankPostingReference;
    private final EndOfDayConfirmationSnapshot endOfDayConfirmationEvidence;
    private final ReversalInstructionIdentity reversalInstruction;
    private final ReversalAuthorizationEvidence reversalAuthorizationEvidence;
    private final ReversalSnapshot reversalEvidence;
    private final PaymentFailure failure;
    private final long businessVersion;
    private final Instant receivedAt;
    private final Instant updatedAt;
    private final Instant finalizedAt;

    private PaymentState(Builder builder) {
        paymentId = Objects.requireNonNull(builder.paymentId, "Payment ID");
        publicPaymentReference = Objects.requireNonNull(
                builder.publicPaymentReference,
                "Public Payment reference"
        );
        source = Objects.requireNonNull(builder.source, "Payment source");
        externalPaymentReference = Objects.requireNonNull(
                builder.externalPaymentReference,
                "External Payment reference"
        );
        externalSubscriptionReference = Objects.requireNonNull(
                builder.externalSubscriptionReference,
                "External Subscription reference"
        );
        requestIdentity = Objects.requireNonNull(
                builder.requestIdentity,
                "Request identity"
        );
        financialInstitutionCode = builder.financialInstitutionCode;
        debtorAccountReference = builder.debtorAccountReference;
        requestedAmount = Objects.requireNonNull(
                builder.requestedAmount,
                "Requested amount"
        );
        multiEntrySelected = builder.multiEntrySelected;
        financialAuthorization = builder.financialAuthorization;
        treasuryAllocationIntent = Objects.requireNonNull(
                builder.treasuryAllocationIntent,
                "Treasury allocation intent"
        );
        allocationIntentFingerprint = Objects.requireNonNull(
                builder.allocationIntentFingerprint,
                "Allocation intent fingerprint"
        );
        initiationContext = builder.initiationContext;
        customerConfirmationEvidence =
                builder.customerConfirmationEvidence;
        confirmationChallenge = builder.confirmationChallenge;
        status = Objects.requireNonNull(builder.status, "Payment status");
        authorizationEvidence = builder.authorizationEvidence;
        sixpayAuthorizationDecision = builder.sixpayAuthorizationDecision;
        bankingVerificationEvidence = builder.bankingVerificationEvidence;
        fundsControlEvidence = builder.fundsControlEvidence;
        treasuryResolutionEvidence = builder.treasuryResolutionEvidence;
        treasuryAccountReference = builder.treasuryAccountReference;
        postingInstruction = builder.postingInstruction;
        paymentEventOutcomeEvidence =
                builder.paymentEventOutcomeEvidence;
        bankPostingReference = builder.bankPostingReference;
        endOfDayConfirmationEvidence =
                builder.endOfDayConfirmationEvidence;
        reversalInstruction = builder.reversalInstruction;
        reversalAuthorizationEvidence =
                builder.reversalAuthorizationEvidence;
        reversalEvidence = builder.reversalEvidence;
        failure = builder.failure;
        businessVersion = builder.businessVersion;
        receivedAt = Objects.requireNonNull(
                builder.receivedAt,
                "Received instant"
        );
        updatedAt = Objects.requireNonNull(
                builder.updatedAt,
                "Updated instant"
        );
        finalizedAt = builder.finalizedAt;

        validate();
    }

    private void validate() {
        if (source != PaymentSource.TRESOR_PAY) {
            throw new IllegalArgumentException(
                    "Payment source must be TRESOR_PAY"
            );
        }
        if (debtorAccountReference != null
                && (financialInstitutionCode == null
                || !financialInstitutionCode.equals(
                        debtorAccountReference.financialInstitutionCode()
                ))) {
            throw new IllegalArgumentException(
                    "Debtor-account institution must match Payment"
            );
        }
        if (!requestedAmount.isPositive()
                || !requestedAmount.equals(
                        treasuryAllocationIntent.totalAmount()
                )) {
            throw new IllegalArgumentException(
                    "Requested amount and allocation total are inconsistent"
            );
        }
        if (!multiEntrySelected && financialAuthorization != null) {
            throw new IllegalArgumentException("Legacy Payment cannot contain v2 authorization");
        }
        if (multiEntrySelected && financialAuthorization == null
                && (confirmationChallenge != null || requiresVerifiedConfirmation(status)
                        || postingInstruction != null || fundsControlEvidence != null)) {
            throw new IllegalArgumentException("V2 financial authorization is required before confirmation");
        }
        if (financialAuthorization != null && (!requestedAmount.equals(financialAuthorization.principal())
                || !financialInstitutionCode().equals(financialAuthorization.treasury().financialInstitutionCode())
                || (treasuryAccountReference != null && !treasuryAccountReference.equals(financialAuthorization.treasury()))
                || (fundsControlEvidence != null && !financialAuthorization.total().equals(fundsControlEvidence.checkedAmount()))
                || (postingInstruction != null && !financialAuthorization.fingerprint().equals(postingInstruction.instructionFingerprint())))) {
            throw new IllegalArgumentException("Frozen financial authorization conflicts with Payment evidence");
        }
        if (businessVersion <= 0) {
            throw new IllegalArgumentException(
                    "Business version must be positive"
            );
        }
        if (updatedAt.isBefore(receivedAt)) {
            throw new IllegalArgumentException(
                    "Updated instant must not precede receipt"
            );
        }
        if (status.isTerminal()) {
            if (finalizedAt == null
                    || finalizedAt.isBefore(receivedAt)
                    || finalizedAt.isBefore(updatedAt)) {
                throw new IllegalArgumentException(
                        "Terminal Payment requires a valid finalizedAt"
                );
            }
        } else if (finalizedAt != null) {
            throw new IllegalArgumentException(
                    "Non-terminal Payment must not have finalizedAt"
            );
        }

        if (postingInstruction != null) {
            if (!postingInstruction.amount().equals(authorizedAmount())
                    || !postingInstruction
                            .accountBindingFingerprint()
                            .equals(
                                    debtorAccountReference
                                            .bindingFingerprint()
                            )) {
                throw new IllegalArgumentException(
                        "Posting instruction is not bound to Payment"
                );
            }
        }

        if (paymentEventOutcomeEvidence != null) {
            if (postingInstruction == null
                    || !postingInstruction.instructionId().equals(
                            paymentEventOutcomeEvidence
                                    .postingInstructionId()
                    )
                    || !postingInstruction.idempotencyKey().equals(
                            paymentEventOutcomeEvidence
                                    .postingCommandIdempotencyKey()
                    )) {
                throw new IllegalArgumentException(
                        "Payment event outcome is not bound to the authorized instruction"
                );
            }
            paymentEventOutcomeEvidence.bankPostingReference().ifPresent(
                    reference -> {
                        if (bankPostingReference != null
                                && !bankPostingReference.equals(reference)) {
                            throw new IllegalArgumentException(
                                    "Atomic bank posting reference is immutable"
                            );
                        }
                    }
            );
        }

        if (reversalInstruction != null) {
            if (reversalAuthorizationEvidence == null
                    || reversalEvidence == null
                    || !reversalInstruction.instructionId().equals(
                            reversalEvidence.reversalInstructionId()
                    )
                    || !reversalInstruction.idempotencyKey().equals(
                            reversalEvidence
                                    .reversalCommandIdempotencyKey()
                    )) {
                throw new IllegalArgumentException(
                        "Reversal state is structurally inconsistent"
                );
            }
        }

        if (sixpayAuthorizationDecision != null) {
            if (sixpayAuthorizationDecision.decidedAt().isBefore(receivedAt)) {
                throw new IllegalArgumentException(
                        "SIXPAY authorization decision must not precede receipt"
                );
            }
            if (sixpayAuthorizationDecision.decidedAt().isAfter(updatedAt)) {
                throw new IllegalArgumentException(
                        "SIXPAY authorization decision must not follow updatedAt"
                );
            }
        }

        validateInitiationAndConfirmationCoherence();
        validateConfirmationChallengeCoherence();
        validateLifecycleCoherence();
    }

    private void validateInitiationAndConfirmationCoherence() {
        if (status == PaymentStatus.PENDING_CONFIRMATION
                && initiationContext == null) {
            throw new IllegalArgumentException(
                    "PENDING_CONFIRMATION requires initiation context"
            );
        }

        if (customerConfirmationEvidence != null
                && initiationContext == null) {
            throw new IllegalArgumentException(
                    "Customer confirmation evidence requires initiation context"
            );
        }

        if (customerConfirmationEvidence != null) {
            Instant confirmedAt =
                    customerConfirmationEvidence.confirmedAt();

            if (confirmedAt.isBefore(receivedAt)) {
                throw new IllegalArgumentException(
                        "Customer confirmation evidence must not precede receipt"
                );
            }
            if (confirmedAt.isAfter(updatedAt)) {
                throw new IllegalArgumentException(
                        "Customer confirmation evidence must not follow updatedAt"
                );
            }
        }

        if (status == PaymentStatus.RECEIVED
                && customerConfirmationEvidence != null) {
            throw new IllegalArgumentException(
                    "RECEIVED must not contain customer confirmation evidence"
            );
        }

        if (status == PaymentStatus.PENDING_CONFIRMATION
                && customerConfirmationEvidence != null) {
            throw new IllegalArgumentException(
                    "PENDING_CONFIRMATION must not contain accepted confirmation evidence"
            );
        }

        /*
         * A state without initiationContext is a legacy pre-command-API state.
         * With the banking-first lifecycle, initiation context may legitimately
         * exist before customer confirmation while the Payment is RECEIVED,
         * BANKING_VERIFICATION_PENDING or PENDING_CONFIRMATION.
         *
         * REJECTED and FAILED are deliberately excluded because they can be
         * reached before OTP confirmation. Confirmation evidence is mandatory
         * only for states that are semantically downstream of a successful OTP.
         */
        if (initiationContext != null
                && requiresVerifiedConfirmation(status)
                && customerConfirmationEvidence == null
                && !hasVerifiedConfirmationChallenge()) {
            throw new IllegalArgumentException(
                    "Post-confirmation Payment requires verified confirmation challenge"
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

    private void validateConfirmationChallengeCoherence() {
        if (confirmationChallenge == null) {
            return;
        }

        if (status == PaymentStatus.RECEIVED) {
            throw new IllegalArgumentException(
                    "RECEIVED Payment must not contain a confirmation challenge"
            );
        }

        ConfirmationChallengeBinding binding =
                confirmationChallenge.binding();

        if (!publicPaymentReference.equals(binding.paymentReference())) {
            throw new IllegalArgumentException(
                    "Confirmation challenge is not bound to Payment reference"
            );
        }

        String expectedAccountReference =
                bankingVerificationEvidence == null
                        ? debtorAccountReference.integrationAccountToken()
                        : bankingVerificationEvidence
                                .accountReferenceOptional()
                                .orElse(
                                        debtorAccountReference
                                                .integrationAccountToken()
                                );

        if (!expectedAccountReference.equals(
                binding.debtorAccountReference()
        )) {
            throw new IllegalArgumentException(
                    "Confirmation challenge is not bound to verified debtor account"
            );
        }

        if (bankingVerificationEvidence != null) {
            bankingVerificationEvidence
                    .customerReferenceOptional()
                    .ifPresent(expectedCustomerReference -> {
                        if (!expectedCustomerReference.equals(
                                binding.customerReference()
                        )) {
                            throw new IllegalArgumentException(
                                    "Confirmation challenge is not bound "
                                            + "to verified customer"
                            );
                        }
                    });
        }

        if (!authorizedAmount().equals(binding.amount())) {
            throw new IllegalArgumentException(
                    "Confirmation challenge is not bound to Payment amount"
            );
        }
    }

    private void validateLifecycleCoherence() {
        switch (status) {
            case RECEIVED, BANKING_VERIFICATION_PENDING -> {
                // Banking verification has not completed yet.
            }
            case PENDING_CONFIRMATION -> requireBankingVerified();
            case AUTHORIZATION_CHECKING -> requireBankingVerified();
            case FUNDS_CONTROL_PENDING -> {
                requireBankingVerified();
                requireAuthorizationApproved();
            }
            case TREASURY_ACCOUNT_RESOLUTION_PENDING -> {
                requireAuthorizationApproved();
                requireBankingVerified();
            }
            case APPROVED_FOR_POSTING -> {
                requireFavorablePrePostingEvidence();
                requireTreasuryResolved();
            }
            case POSTING_PENDING -> {
                requireFavorablePrePostingEvidence();
                requireTreasuryResolved();
                requirePostingInstruction();
            }
            case POSTING_OUTCOME_UNKNOWN -> {
                requirePostingInstruction();
                requirePaymentEventOutcome(PaymentEventOutcome.UNKNOWN);
            }
            case DEBIT_CONFIRMED -> throw new IllegalArgumentException(
                    "DEBIT_CONFIRMED is not reachable in the atomic T0 MVP"
            );
            case POSTED_PENDING_TFJ -> {
                requirePostingInstruction();
                requirePaymentEventOutcome(PaymentEventOutcome.COMPLETED);
                requireBankPostingReference();
            }
            case REVERSAL_REQUIRED -> requireBankPostingReference();
            case REVERSAL_PENDING -> {
                requireBankPostingReference();
                requireReversalInstruction();
            }
            case REVERSAL_OUTCOME_UNKNOWN -> {
                requireBankPostingReference();
                requireReversalInstruction();
                if (reversalEvidence.outcome().isEmpty()
                        || reversalEvidence.outcome()
                                .orElseThrow()
                                .outcome()
                                != ReversalOutcome.UNKNOWN) {
                    throw new IllegalArgumentException(
                            "Reversal-outcome-unknown state requires UNKNOWN evidence"
                    );
                }
            }
            case REJECTED -> {
                if (failure == null
                        || (failure.failureCategory()
                                != FailureCategory.BUSINESS_REJECTION
                        && failure.failureCategory()
                                != FailureCategory.SECURITY_REJECTION)) {
                    throw new IllegalArgumentException(
                            "REJECTED requires a business or security failure"
                    );
                }
            }
            case FAILED -> {
                if (failure == null
                        || failure.failureCategory()
                                != FailureCategory.TECHNICAL_FAILURE) {
                    throw new IllegalArgumentException(
                            "FAILED requires a technical failure"
                    );
                }
            }
            case TREASURY_INTEGRATED -> {
                requirePaymentEventOutcome(PaymentEventOutcome.COMPLETED);
                if (endOfDayConfirmationEvidence == null
                        || endOfDayConfirmationEvidence.tfjStatus()
                                != TfjStatus.INTEGRATED) {
                    throw new IllegalArgumentException(
                            "Treasury finality requires matched INTEGRATED evidence"
                    );
                }
            }
            case REVERSED -> {
                requireBankPostingReference();
                requireReversalInstruction();
                if (reversalEvidence.outcome().isEmpty()
                        || reversalEvidence.outcome()
                                .orElseThrow()
                                .outcome()
                                != ReversalOutcome.REVERSED) {
                    throw new IllegalArgumentException(
                            "REVERSED requires authoritative reversed evidence"
                    );
                }
            }
        }
    }

    private void requireAuthorizationApproved() {
        boolean externalAuthorizationApproved =
                authorizationEvidence != null
                        && authorizationEvidence.outcome()
                        == AuthorizationDecisionOutcome.APPROVED;

        boolean sixpayAuthorizationApproved =
                sixpayAuthorizationDecision != null
                        && sixpayAuthorizationDecision.approved();

        if (!externalAuthorizationApproved
                && !sixpayAuthorizationApproved) {
            throw new IllegalArgumentException(
                    "Approved authorization decision is required"
            );
        }
    }

    private void requireBankingVerified() {
        if (bankingVerificationEvidence == null
                || bankingVerificationEvidence.outcome()
                        != BankingVerificationOutcome.VERIFIED) {
            throw new IllegalArgumentException(
                    "Verified banking evidence is required"
            );
        }
    }

    private void requireFundsVerified() {
        if (fundsControlEvidence == null
                || fundsControlEvidence.outcome()
                        != FundsControlOutcome.VERIFIED) {
            throw new IllegalArgumentException(
                    "Verified funds evidence is required"
            );
        }
    }

    private void requireTreasuryResolved() {
        if (treasuryResolutionEvidence == null
                || treasuryResolutionEvidence.resolutionOutcome()
                        != TreasuryResolutionOutcome.RESOLVED
                || treasuryAccountReference == null) {
            throw new IllegalArgumentException(
                    "Resolved Treasury evidence is required"
            );
        }
    }

    private void requireFavorablePrePostingEvidence() {
        requireAuthorizationApproved();
        requireBankingVerified();
    }

    private void requirePostingInstruction() {
        if (postingInstruction == null) {
            throw new IllegalArgumentException(
                    "Posting instruction is required"
            );
        }
    }


    private void requirePaymentEventOutcome(
            PaymentEventOutcome expected
    ) {
        if (paymentEventOutcomeEvidence == null
                || paymentEventOutcomeEvidence.outcome() != expected) {
            throw new IllegalArgumentException(
                    "Payment event outcome " + expected + " is required"
            );
        }
    }

    private void requireBankPostingReference() {
        if (bankPostingReference == null) {
            throw new IllegalArgumentException(
                    "Original bank posting reference is required"
            );
        }
    }

    private void requireReversalInstruction() {
        if (reversalInstruction == null
                || reversalAuthorizationEvidence == null
                || reversalEvidence == null) {
            throw new IllegalArgumentException(
                    "Authorized reversal instruction is required"
            );
        }
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public PaymentId paymentId() {
        return paymentId;
    }

    public PublicPaymentReference publicPaymentReference() {
        return publicPaymentReference;
    }

    public PaymentSource source() {
        return source;
    }

    public ExternalPaymentReference externalPaymentReference() {
        return externalPaymentReference;
    }

    public ExternalSubscriptionReference externalSubscriptionReference() {
        return externalSubscriptionReference;
    }

    public PaymentRequestIdentity requestIdentity() {
        return requestIdentity;
    }

    public FinancialInstitutionCode financialInstitutionCode() {
        if (financialInstitutionCode == null) {
            throw new IllegalStateException(
                    "Financial institution has not been resolved"
            );
        }
        return financialInstitutionCode;
    }

    public Optional<FinancialInstitutionCode> optionalFinancialInstitutionCode() {
        return Optional.ofNullable(financialInstitutionCode);
    }

    /**
     * Returns the canonical debtor account for account-bound processing.
     *
     * <p>Pre-resolution NIU flows must use
     * {@link #optionalDebtorAccountReference()}.</p>
     */
    public DebtorAccountReference debtorAccountReference() {
        if (debtorAccountReference == null) {
            throw new IllegalStateException(
                    "Canonical debtor account has not been resolved"
            );
        }
        return debtorAccountReference;
    }

    public Optional<DebtorAccountReference>
            optionalDebtorAccountReference() {
        return Optional.ofNullable(debtorAccountReference);
    }

    /** Persisted layout discriminator for legacy recovery only; never a runtime feature flag. */
    public boolean multiEntrySelected() { return multiEntrySelected; }

    public Optional<FinancialAuthorizationContext> financialAuthorization() {
        return Optional.ofNullable(financialAuthorization);
    }

    /** Amount to authorize and debit, never the business principal for v2. */
    public Money authorizedAmount() {
        if (!multiEntrySelected) return requestedAmount;
        return financialAuthorization().orElseThrow(() ->
                new IllegalStateException("V2 financial authorization is not frozen")).total();
    }

    public Money requestedAmount() {
        return requestedAmount;
    }

    public TreasuryAllocationIntent treasuryAllocationIntent() {
        return treasuryAllocationIntent;
    }

    public EvidenceFingerprint allocationIntentFingerprint() {
        return allocationIntentFingerprint;
    }

    public Optional<PaymentInitiationContext> initiationContext() {
        return Optional.ofNullable(initiationContext);
    }

    public Optional<CustomerConfirmationEvidence>
            customerConfirmationEvidence() {
        return Optional.ofNullable(customerConfirmationEvidence);
    }

    public Optional<ConfirmationChallenge> confirmationChallenge() {
        return Optional.ofNullable(confirmationChallenge);
    }

    public PaymentStatus status() {
        return status;
    }

    public Optional<AuthorizationEvidenceSnapshot> authorizationEvidence() {
        return Optional.ofNullable(authorizationEvidence);
    }

    public Optional<SixpayAuthorizationDecisionSnapshot>
            sixpayAuthorizationDecision() {
        return Optional.ofNullable(sixpayAuthorizationDecision);
    }

    public Optional<BankingVerificationSnapshot>
            bankingVerificationEvidence() {
        return Optional.ofNullable(bankingVerificationEvidence);
    }

    public Optional<FundsControlSnapshot> fundsControlEvidence() {
        return Optional.ofNullable(fundsControlEvidence);
    }

    public Optional<TreasuryAccountResolutionSnapshot>
            treasuryResolutionEvidence() {
        return Optional.ofNullable(treasuryResolutionEvidence);
    }

    public Optional<TreasuryAccountReference> treasuryAccountReference() {
        return Optional.ofNullable(treasuryAccountReference);
    }

    public Optional<PostingInstructionIdentity> postingInstruction() {
        return Optional.ofNullable(postingInstruction);
    }


    public Optional<PaymentEventOutcomeSnapshot>
            paymentEventOutcomeEvidence() {
        return Optional.ofNullable(paymentEventOutcomeEvidence);
    }

    public Optional<BankPostingReference> bankPostingReference() {
        return Optional.ofNullable(bankPostingReference);
    }

    public Optional<EndOfDayConfirmationSnapshot>
            endOfDayConfirmationEvidence() {
        return Optional.ofNullable(endOfDayConfirmationEvidence);
    }

    public Optional<ReversalInstructionIdentity> reversalInstruction() {
        return Optional.ofNullable(reversalInstruction);
    }

    public Optional<ReversalAuthorizationEvidence>
            reversalAuthorizationEvidence() {
        return Optional.ofNullable(reversalAuthorizationEvidence);
    }

    public Optional<ReversalSnapshot> reversalEvidence() {
        return Optional.ofNullable(reversalEvidence);
    }

    public Optional<PaymentFailure> failure() {
        return Optional.ofNullable(failure);
    }

    public long businessVersion() {
        return businessVersion;
    }

    public Instant receivedAt() {
        return receivedAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public Optional<Instant> finalizedAt() {
        return Optional.ofNullable(finalizedAt);
    }


    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof PaymentState that)) {
            return false;
        }
        return businessVersion == that.businessVersion
                && paymentId.equals(that.paymentId)
                && publicPaymentReference.equals(
                        that.publicPaymentReference
                )
                && source == that.source
                && externalPaymentReference.equals(
                        that.externalPaymentReference
                )
                && externalSubscriptionReference.equals(
                        that.externalSubscriptionReference
                )
                && requestIdentity.equals(that.requestIdentity)
                && financialInstitutionCode.equals(
                        that.financialInstitutionCode
                )
                && Objects.equals(
                        debtorAccountReference,
                        that.debtorAccountReference
                )
                && requestedAmount.equals(that.requestedAmount)
                && multiEntrySelected == that.multiEntrySelected
                && Objects.equals(financialAuthorization, that.financialAuthorization)
                && treasuryAllocationIntent.equals(
                        that.treasuryAllocationIntent
                )
                && allocationIntentFingerprint.equals(
                        that.allocationIntentFingerprint
                )
                && Objects.equals(
                        initiationContext,
                        that.initiationContext
                )
                && Objects.equals(
                        customerConfirmationEvidence,
                        that.customerConfirmationEvidence
                )
                && Objects.equals(
                        confirmationChallenge,
                        that.confirmationChallenge
                )
                && status == that.status
                && Objects.equals(
                        authorizationEvidence,
                        that.authorizationEvidence
                )
                && Objects.equals(
                        sixpayAuthorizationDecision,
                        that.sixpayAuthorizationDecision
                )
                && Objects.equals(
                        bankingVerificationEvidence,
                        that.bankingVerificationEvidence
                )
                && Objects.equals(
                        fundsControlEvidence,
                        that.fundsControlEvidence
                )
                && Objects.equals(
                        treasuryResolutionEvidence,
                        that.treasuryResolutionEvidence
                )
                && Objects.equals(
                        treasuryAccountReference,
                        that.treasuryAccountReference
                )
                && Objects.equals(
                        postingInstruction,
                        that.postingInstruction
                )
                && Objects.equals(
                        paymentEventOutcomeEvidence,
                        that.paymentEventOutcomeEvidence
                )
                && Objects.equals(
                        bankPostingReference,
                        that.bankPostingReference
                )
                && Objects.equals(
                        endOfDayConfirmationEvidence,
                        that.endOfDayConfirmationEvidence
                )
                && Objects.equals(
                        reversalInstruction,
                        that.reversalInstruction
                )
                && Objects.equals(
                        reversalAuthorizationEvidence,
                        that.reversalAuthorizationEvidence
                )
                && Objects.equals(
                        reversalEvidence,
                        that.reversalEvidence
                )
                && Objects.equals(failure, that.failure)
                && receivedAt.equals(that.receivedAt)
                && updatedAt.equals(that.updatedAt)
                && Objects.equals(finalizedAt, that.finalizedAt);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                paymentId,
                publicPaymentReference,
                source,
                externalPaymentReference,
                externalSubscriptionReference,
                requestIdentity,
                financialInstitutionCode,
                debtorAccountReference,
                requestedAmount,
                multiEntrySelected,
                financialAuthorization,
                treasuryAllocationIntent,
                allocationIntentFingerprint,
                initiationContext,
                customerConfirmationEvidence,
                confirmationChallenge,
                status,
                authorizationEvidence,
                bankingVerificationEvidence,
                fundsControlEvidence,
                treasuryResolutionEvidence,
                treasuryAccountReference,
                postingInstruction,
                paymentEventOutcomeEvidence,
                bankPostingReference,
                endOfDayConfirmationEvidence,
                reversalInstruction,
                reversalAuthorizationEvidence,
                reversalEvidence,
                failure,
                businessVersion,
                receivedAt,
                updatedAt,
                finalizedAt
        );
    }

    @Override
    public String toString() {
        return "PaymentState[paymentId=" + paymentId
                + ", publicReference=" + publicPaymentReference
                + ", status=" + status
                + ", businessVersion=" + businessVersion
                + ", receivedAt=" + receivedAt
                + ", updatedAt=" + updatedAt
                + ", finalizedAt=" + finalizedAt + "]";
    }

    public static final class Builder {

        private PaymentId paymentId;
        private PublicPaymentReference publicPaymentReference;
        private PaymentSource source;
        private ExternalPaymentReference externalPaymentReference;
        private ExternalSubscriptionReference externalSubscriptionReference;
        private PaymentRequestIdentity requestIdentity;
        private FinancialInstitutionCode financialInstitutionCode;
        private DebtorAccountReference debtorAccountReference;
        private Money requestedAmount;
        private boolean multiEntrySelected;
        private FinancialAuthorizationContext financialAuthorization;
        private TreasuryAllocationIntent treasuryAllocationIntent;
        private EvidenceFingerprint allocationIntentFingerprint;
        private PaymentInitiationContext initiationContext;
        private CustomerConfirmationEvidence customerConfirmationEvidence;
        private ConfirmationChallenge confirmationChallenge;
        private PaymentStatus status;
        private AuthorizationEvidenceSnapshot authorizationEvidence;
        private SixpayAuthorizationDecisionSnapshot sixpayAuthorizationDecision;
        private BankingVerificationSnapshot bankingVerificationEvidence;
        private FundsControlSnapshot fundsControlEvidence;
        private TreasuryAccountResolutionSnapshot treasuryResolutionEvidence;
        private TreasuryAccountReference treasuryAccountReference;
        private PostingInstructionIdentity postingInstruction;
        private PaymentEventOutcomeSnapshot paymentEventOutcomeEvidence;
        private BankPostingReference bankPostingReference;
        private EndOfDayConfirmationSnapshot endOfDayConfirmationEvidence;
        private ReversalInstructionIdentity reversalInstruction;
        private ReversalAuthorizationEvidence reversalAuthorizationEvidence;
        private ReversalSnapshot reversalEvidence;
        private PaymentFailure failure;
        private long businessVersion;
        private Instant receivedAt;
        private Instant updatedAt;
        private Instant finalizedAt;

        private Builder() {
        }

        private Builder(PaymentState state) {
            paymentId = state.paymentId;
            publicPaymentReference = state.publicPaymentReference;
            source = state.source;
            externalPaymentReference = state.externalPaymentReference;
            externalSubscriptionReference =
                    state.externalSubscriptionReference;
            requestIdentity = state.requestIdentity;
            financialInstitutionCode = state.financialInstitutionCode;
            debtorAccountReference = state.debtorAccountReference;
            requestedAmount = state.requestedAmount;
            multiEntrySelected = state.multiEntrySelected;
            financialAuthorization = state.financialAuthorization;
            treasuryAllocationIntent = state.treasuryAllocationIntent;
            allocationIntentFingerprint =
                    state.allocationIntentFingerprint;
            initiationContext = state.initiationContext;
            customerConfirmationEvidence =
                    state.customerConfirmationEvidence;
            confirmationChallenge = state.confirmationChallenge;
            status = state.status;
            authorizationEvidence = state.authorizationEvidence;
            sixpayAuthorizationDecision = state.sixpayAuthorizationDecision;
            bankingVerificationEvidence =
                    state.bankingVerificationEvidence;
            fundsControlEvidence = state.fundsControlEvidence;
            treasuryResolutionEvidence =
                    state.treasuryResolutionEvidence;
            treasuryAccountReference = state.treasuryAccountReference;
            postingInstruction = state.postingInstruction;
            paymentEventOutcomeEvidence =
                    state.paymentEventOutcomeEvidence;
            bankPostingReference = state.bankPostingReference;
            endOfDayConfirmationEvidence =
                    state.endOfDayConfirmationEvidence;
            reversalInstruction = state.reversalInstruction;
            reversalAuthorizationEvidence =
                    state.reversalAuthorizationEvidence;
            reversalEvidence = state.reversalEvidence;
            failure = state.failure;
            businessVersion = state.businessVersion;
            receivedAt = state.receivedAt;
            updatedAt = state.updatedAt;
            finalizedAt = state.finalizedAt;
        }

        public Builder paymentId(PaymentId value) {
            paymentId = value;
            return this;
        }

        public Builder publicPaymentReference(
                PublicPaymentReference value
        ) {
            publicPaymentReference = value;
            return this;
        }

        public Builder source(PaymentSource value) {
            source = value;
            return this;
        }

        public Builder externalPaymentReference(
                ExternalPaymentReference value
        ) {
            externalPaymentReference = value;
            return this;
        }

        public Builder externalSubscriptionReference(
                ExternalSubscriptionReference value
        ) {
            externalSubscriptionReference = value;
            return this;
        }

        public Builder requestIdentity(PaymentRequestIdentity value) {
            requestIdentity = value;
            return this;
        }

        public Builder financialInstitutionCode(
                FinancialInstitutionCode value
        ) {
            financialInstitutionCode = value;
            return this;
        }

        public Builder debtorAccountReference(
                DebtorAccountReference value
        ) {
            debtorAccountReference = value;
            return this;
        }

        public Builder multiEntrySelected(boolean value) {
            multiEntrySelected = value;
            return this;
        }

        public Builder financialAuthorization(FinancialAuthorizationContext value) {
            financialAuthorization = value;
            return this;
        }

        public Builder requestedAmount(Money value) {
            requestedAmount = value;
            return this;
        }

        public Builder treasuryAllocationIntent(
                TreasuryAllocationIntent value
        ) {
            treasuryAllocationIntent = value;
            return this;
        }

        public Builder allocationIntentFingerprint(
                EvidenceFingerprint value
        ) {
            allocationIntentFingerprint = value;
            return this;
        }

        public Builder initiationContext(
                PaymentInitiationContext value
        ) {
            initiationContext = value;
            return this;
        }

        public Builder customerConfirmationEvidence(
                CustomerConfirmationEvidence value
        ) {
            customerConfirmationEvidence = value;
            return this;
        }

        public Builder confirmationChallenge(
                ConfirmationChallenge value
        ) {
            confirmationChallenge = value;
            return this;
        }

        public Builder status(PaymentStatus value) {
            status = value;
            return this;
        }

        public Builder authorizationEvidence(
                AuthorizationEvidenceSnapshot value
        ) {
            authorizationEvidence = value;
            return this;
        }

        public Builder sixpayAuthorizationDecision(
                SixpayAuthorizationDecisionSnapshot value
        ) {
            sixpayAuthorizationDecision = value;
            return this;
        }

        public Builder bankingVerificationEvidence(
                BankingVerificationSnapshot value
        ) {
            bankingVerificationEvidence = value;
            return this;
        }

        public Builder fundsControlEvidence(
                FundsControlSnapshot value
        ) {
            fundsControlEvidence = value;
            return this;
        }

        public Builder treasuryResolutionEvidence(
                TreasuryAccountResolutionSnapshot value
        ) {
            treasuryResolutionEvidence = value;
            return this;
        }

        public Builder treasuryAccountReference(
                TreasuryAccountReference value
        ) {
            treasuryAccountReference = value;
            return this;
        }

        public Builder postingInstruction(
                PostingInstructionIdentity value
        ) {
            postingInstruction = value;
            return this;
        }


        public Builder paymentEventOutcomeEvidence(
                PaymentEventOutcomeSnapshot value
        ) {
            paymentEventOutcomeEvidence = value;
            return this;
        }

        public Builder bankPostingReference(
                BankPostingReference value
        ) {
            bankPostingReference = value;
            return this;
        }

        public Builder endOfDayConfirmationEvidence(
                EndOfDayConfirmationSnapshot value
        ) {
            endOfDayConfirmationEvidence = value;
            return this;
        }

        public Builder reversalInstruction(
                ReversalInstructionIdentity value
        ) {
            reversalInstruction = value;
            return this;
        }

        public Builder reversalAuthorizationEvidence(
                ReversalAuthorizationEvidence value
        ) {
            reversalAuthorizationEvidence = value;
            return this;
        }

        public Builder reversalEvidence(ReversalSnapshot value) {
            reversalEvidence = value;
            return this;
        }

        public Builder failure(PaymentFailure value) {
            failure = value;
            return this;
        }

        public Builder businessVersion(long value) {
            businessVersion = value;
            return this;
        }

        public Builder receivedAt(Instant value) {
            receivedAt = value;
            return this;
        }

        public Builder updatedAt(Instant value) {
            updatedAt = value;
            return this;
        }

        public Builder finalizedAt(Instant value) {
            finalizedAt = value;
            return this;
        }

        public PaymentState build() {
            return new PaymentState(this);
        }
    }
}
