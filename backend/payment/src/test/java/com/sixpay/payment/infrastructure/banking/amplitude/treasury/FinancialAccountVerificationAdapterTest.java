package com.sixpay.payment.infrastructure.banking.amplitude.treasury;

import com.sixpay.common.context.CorrelationId;
import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.payment.domain.model.financial.FinancialAccountReference;
import org.junit.jupiter.api.Test;

import java.util.Currency;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class FinancialAccountVerificationAdapterTest {
    private static final FinancialInstitutionCode BANK = FinancialInstitutionCode.of("BANK_CM");
    private static final Currency XAF = Currency.getInstance("XAF");
    private static final CorrelationId CORRELATION = CorrelationId.of("fes1-test");
    private static final List<FinancialAccountReference> ACCOUNTS =
            List.of(FinancialAccountReference.parse("00001-000222-01"));

    @Test
    void confirmsExactBankIdentityAndExplicitCurrency() {
        var adapter = new FinancialAccountVerificationAdapter(BANK, (age, ncp, correlation) -> {
            assertEquals("00001", age);
            assertEquals("000222", ncp);
            assertEquals(CORRELATION, correlation);
            return success("00001", "000222", "01", "001");
        }, key -> {
            assertEquals("FIN.BANK_CM.XAF.BANK_DEV", key);
            return "001";
        });
        assertDoesNotThrow(() -> adapter.verify(BANK, XAF, ACCOUNTS, CORRELATION));
    }

    @Test
    void rejectsUnknownResponseWrongIdentityAndCurrency() {
        for (var response : List.of(
                new TreasuryAccountLookupResponse("COMPTE_INEXISTANT", null, null),
                new TreasuryAccountLookupResponse("SUCCESS", null, null),
                success("00002", "000222", "01", "001"),
                success("00001", "000223", "01", "001"),
                success("00001", "000222", "02", "001"),
                success("00001", "000222", "01", "999"))) {
            var adapter = new FinancialAccountVerificationAdapter(BANK, (a, n, c) -> response, k -> "001");
            assertThrows(IllegalStateException.class, () -> adapter.verify(BANK, XAF, ACCOUNTS, CORRELATION));
        }
    }

    @Test
    void wrongInstitutionAndMissingCurrencyMappingNeverCallBank() {
        AtomicInteger calls = new AtomicInteger();
        var adapter = new FinancialAccountVerificationAdapter(BANK, (a, n, c) -> {
            calls.incrementAndGet();
            return success(a, n, "01", "001");
        }, k -> null);
        assertThrows(IllegalStateException.class, () -> adapter.verify(BANK, XAF, ACCOUNTS, CORRELATION));
        assertThrows(IllegalStateException.class, () -> adapter.verify(
                FinancialInstitutionCode.of("OTHER"), XAF, ACCOUNTS, CORRELATION));
        assertEquals(0, calls.get());
    }

    private static TreasuryAccountLookupResponse success(String age, String ncp, String key, String dev) {
        return new TreasuryAccountLookupResponse("SUCCESS", null,
                new TreasuryAccountLookupResponse.TreasuryBankAccount(
                        ncp, age, dev, null, key, null, null, null, null, null,
                        null, null, null, null, null));
    }
}
