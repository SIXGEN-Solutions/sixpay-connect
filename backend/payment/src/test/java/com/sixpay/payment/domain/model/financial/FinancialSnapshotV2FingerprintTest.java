package com.sixpay.payment.domain.model.financial;

import com.sixpay.payment.domain.model.ConfirmationChallengeBinding;
import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.payment.domain.model.PaymentId;
import com.sixpay.payment.domain.model.PublicPaymentReference;
import com.sixpay.sharedkernel.domain.valueobject.Money;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FinancialSnapshotV2FingerprintTest {
    private static final Instant T0 = Instant.parse("2026-12-26T14:00:00Z");
    private static final String DEBTOR = "00001-000111-01";
    private static final String CUT = "00002-000222-01";
    private static final String FEE = "00001-000333-01";
    private static final String TAX = "00001-000444-01";
    private static final PublicPaymentReference REF = PublicPaymentReference.of("PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV");

    @Test
    void fingerprintBindsEachFinancialLegAndIsStableForSameLogicalRequest() {
        var original = snapshot("100", "20", FEE, "00001-000999-01", "TECH", false);
        var expected = FinancialSnapshotV2Fingerprint.from(original);
        assertEquals(expected, FinancialSnapshotV2Fingerprint.from(
                snapshot("100.00", "20", FEE, "00001-000999-01", "TECH", false)));
        // Principal and TTC remain unchanged; modifying allocation or liaison still changes fingerprint.
        assertNotEquals(expected, FinancialSnapshotV2Fingerprint.from(
                snapshot("90", "30", FEE, "00001-000999-01", "TECH", false)));
        assertNotEquals(expected, FinancialSnapshotV2Fingerprint.from(
                snapshot("100", "20", "00001-000555-01", "00001-000999-01", "TECH", false)));
        assertNotEquals(expected, FinancialSnapshotV2Fingerprint.from(
                snapshot("100", "20", FEE, "00001-000998-01", "TECH", false)));
        assertNotEquals(expected, FinancialSnapshotV2Fingerprint.from(
                snapshot("100", "20", FEE, "00001-000999-01", "OTHER", false)));
        assertEquals(expected, FinancialSnapshotV2Fingerprint.from(
                snapshot("100", "20", FEE, "00001-000999-01", "TECH", true)));
        assertTrue(expected.value().matches("v1:sha256:[0-9a-f]{64}"));
    }

    @Test
    void candidateOtpBindingUsesCustomerTtcAndRejectsMismatches() {
        var original = new ConfirmationChallengeBinding(REF, "customer", DEBTOR, money("1000"));
        var snapshot = snapshot("100", "20", FEE, "00001-000999-01", "TECH", false);
        var bound = original.withFinancialSnapshot(snapshot);
        assertEquals(money("1120"), bound.amount());
        assertEquals(money("1000"), original.amount());
        assertEquals(original.customerReference(), bound.customerReference());
        assertEquals(original.debtorAccountReference(), bound.debtorAccountReference());
        assertEquals(original.paymentReference(), bound.paymentReference());
        var wrong = new ConfirmationChallengeBinding(REF, "customer", DEBTOR, money("999"));
        assertThrows(IllegalArgumentException.class, () -> wrong.withFinancialSnapshot(snapshot));
        var wrongAccount = new ConfirmationChallengeBinding(REF, "customer", CUT, money("1000"));
        assertThrows(IllegalArgumentException.class, () -> wrongAccount.withFinancialSnapshot(snapshot));
        var draft = PaymentFinancialEventSnapshot.draft(UUID.randomUUID(), snapshot.paymentId(), REF,
                snapshot.financialInstitutionCode(), DEBTOR, CUT, money("1000"), "v2", T0);
        assertThrows(IllegalArgumentException.class, () -> original.withFinancialSnapshot(draft));
        assertThrows(IllegalArgumentException.class, () -> FinancialSnapshotV2Fingerprint.from(draft));
    }

    private static PaymentFinancialEventSnapshot snapshot(String fee, String tax, String feeAccount,
                                                          String sourceLiaison, String user, boolean bankOutcome) {
        var details = new BankingEventDetails("PAY", null, user, null, null, "PAIEMENT/" + REF.value(),
                bankOutcome ? "BANK-EVENT" : null, bankOutcome ? LocalDate.of(2026, 12, 26) : null,
                bankOutcome ? LocalDate.of(2026, 12, 26) : null, "00001");
        var s = PaymentFinancialEventSnapshot.draft(UUID.randomUUID(), new PaymentId(new UUID(0, 1)),
                REF, FinancialInstitutionCode.of("LRB"), DEBTOR, CUT, money("1000"), "v2", T0, details);
        add(s, FinancialEntryDirection.DEBIT, DEBTOR,
                new BigDecimal("1000").add(new BigDecimal(fee)).add(new BigDecimal(tax)).toPlainString());
        add(s, FinancialEntryDirection.CREDIT, sourceLiaison, "1000");
        add(s, FinancialEntryDirection.DEBIT, "00002-000999-01", "1000");
        add(s, FinancialEntryDirection.CREDIT, CUT, "1000");
        add(s, FinancialEntryDirection.CREDIT, feeAccount, fee);
        add(s, FinancialEntryDirection.CREDIT, TAX, tax);
        s.finalizeAt(T0);
        return s;
    }

    private static void add(PaymentFinancialEventSnapshot s, FinancialEntryDirection direction,
                            String account, String amount) {
        int sequence = s.entries().size() + 1;
        s.addEntry(new PaymentFinancialEntrySnapshot(UUID.randomUUID(), sequence, direction,
                account, money(amount), T0));
    }

    private static Money money(String amount) {
        return Money.of(new BigDecimal(amount), "XAF");
    }
}
