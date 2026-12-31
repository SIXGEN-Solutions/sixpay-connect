package com.sixpay.payment.infrastructure.persistence;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentStateDocumentSchemaArchitectureTest {

    private static final Path DOCUMENT =
            Path.of(
                    "src/main/java/com/sixpay/payment/"
                            + "infrastructure/persistence/"
                            + "PaymentStateDocument.java"
            );

    @Test
    void stateDocumentUsesVersionEightAndGuardsLegacyPayloads()
            throws Exception {

        String source = Files.readString(DOCUMENT);

        assertTrue(source.contains(
                "CURRENT_SCHEMA_VERSION = 8"
        ));

        assertTrue(source.contains(
                "validateSchemaCompatibility()"
        ));

        // Only the dynamic schema is accepted; no fallback to historical layouts.
        assertTrue(source.contains("schemaVersion != CURRENT_SCHEMA_VERSION"));
        assertTrue(source.contains("!Boolean.TRUE.equals(multiEntrySelected)"));
        assertTrue(source.contains("Payment requires the dynamic financial state schema"));
        assertTrue(source.contains("requires initiation context for"));

        assertTrue(source.contains(
                "requiresVerifiedConfirmation(status)"
        ));

        assertTrue(source.contains(
                "BANKING_VERIFICATION_PENDING"
        ));

        assertTrue(source.contains(
                "ConfirmationChallengeStatus.VERIFIED"
        ));

        assertTrue(source.contains(
                "confirmationChallenge.verifiedAt() != null"
        ));

        assertTrue(source.contains(
                "PaymentInitiationContext initiationContext"
        ));

        assertTrue(source.contains(
                "CustomerConfirmationEvidence customerConfirmationEvidence"
        ));

        /*
         * LOT 1.2 — ConfirmationChallenge becomes subordinate persisted
         * state starting with PaymentStateDocument schema v3.
         */
        assertTrue(source.contains(
                "ConfirmationChallenge confirmationChallenge"
        ));

        assertTrue(source.contains(
                ".confirmationChallenge(confirmationChallenge)"
        ));

        /*
         * LOT 1.R4 — schema v4 persists the canonical Customer Verification
         * banking references as part of BankingVerificationSnapshot.
         */

        assertTrue(source.contains(
                "customerReferenceOptional()"
        ));

        assertTrue(source.contains(
                "accountReferenceOptional()"
        ));

        assertTrue(source.contains(
                "requires canonical banking customer/account"
        ));

        /*
         * LOT 2.1.6 - schema v5 persists the Payment-owned local SIXPAY
         * authorization decision while preserving legacy external evidence.
         */
        assertTrue(source.contains(
                "SixpayAuthorizationDecisionSnapshot sixpayAuthorizationDecision"
        ));


        assertTrue(source.contains(
                ".sixpayAuthorizationDecision(sixpayAuthorizationDecision)"
        ));

        assertTrue(source.contains(
                "PaymentEventOutcomeSnapshot paymentEventOutcomeEvidence"
        ));

        assertTrue(!source.contains(
                "PostingOutcomeSnapshot postingOutcomeEvidence"
        ));
    }
}
