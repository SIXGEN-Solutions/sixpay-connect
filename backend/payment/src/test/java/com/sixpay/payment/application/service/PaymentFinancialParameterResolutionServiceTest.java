package com.sixpay.payment.application.service;

import com.sixpay.common.context.CorrelationId;
import com.sixpay.payment.application.port.output.banking.PaymentFinancialAccountVerificationPort;
import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.payment.domain.model.financial.FinancialAccountReference;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters;
import com.sixpay.sharedkernel.domain.valueobject.Money;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PaymentFinancialParameterResolutionServiceTest {
    private static final FinancialInstitutionCode BANK = FinancialInstitutionCode.of("BANK_CM");
    private static final String SCOPE = "FIN.BANK_CM.XAF";
    private static final String TARIFF = SCOPE + ".OP.001";
    private static final CorrelationId CORRELATION = CorrelationId.of("fes1-test");
    private final Map<String, String> config = new HashMap<>();
    private final List<FinancialAccountReference> verified = new ArrayList<>();
    private final List<String> resolvedBranches = new ArrayList<>();
    private boolean wrongBranch;
    private boolean wrongNumber;
    private final PaymentFinancialParameterResolutionService service =
            new PaymentFinancialParameterResolutionService(key -> {
                if (!config.containsKey(key)) throw new IllegalStateException("Missing " + key);
                return config.get(key);
            }, new PaymentFinancialAccountVerificationPort() {
                @Override
                public void verify(FinancialInstitutionCode institution, Currency currency,
                                   List<FinancialAccountReference> accounts, CorrelationId correlation) {
                    assertEquals(BANK, institution);
                    assertEquals(CORRELATION, correlation);
                    verified.addAll(accounts);
                }

                @Override
                public FinancialAccountReference resolve(FinancialInstitutionCode institution, Currency currency,
                                                         String branch, String number, CorrelationId correlation) {
                    assertEquals(BANK, institution);
                    assertEquals(CORRELATION, correlation);
                    assertEquals("000999", number);
                    resolvedBranches.add(branch);
                    return new FinancialAccountReference(wrongBranch ? "00009" : branch,
                            wrongNumber ? "000998" : number, branch.substring(3));
                }
            });

    @Test
    void explicitFreeSameBranchNeedsNoFeeOrLiaisonParameters() {
        config.put(TARIFF + ".COMMISSION_MODE", "NONE");
        var result = resolve("1000", "00001-222-01");
        assertEquals(money("1000"), result.total());
        assertEquals(money("0"), result.commission());
        assertEquals(1, result.allocations().size());
        assertTrue(result.allocations().getFirst().liaison().isEmpty());
        assertEquals(2, verified.size());
        assertTrue(resolvedBranches.isEmpty());
    }

    @Test
    void fixedFeesAndTaxAreCalculatedAndOnlyPositiveFlowsResolved() {
        pricing("FIXED", "101", "19.25");
        config.put(SCOPE + ".COMMISSION_ACCOUNT", "00001-333-01");
        config.put(SCOPE + ".TAX_ACCOUNT", "00001-444-01");
        var result = resolve("1000", "00001-222-01");
        assertEquals(money("101"), result.commission());
        assertEquals(money("19"), result.tax());
        assertEquals(money("1120"), result.total());
        assertEquals(3, result.allocations().size());
        assertThrows(UnsupportedOperationException.class, () -> result.allocations().clear());
        config.clear();
        assertEquals(money("1120"), result.total());
    }

    @Test
    void percentageRoundsCommissionThenTaxInCurrencyPrecision() {
        pricing("PERCENT", "2.5", "19.25");
        config.put(SCOPE + ".COMMISSION_ACCOUNT", "00001-333-01");
        config.put(SCOPE + ".TAX_ACCOUNT", "00001-444-01");
        var result = resolve("1020", "00001-222-01");
        assertEquals(money("26"), result.commission());
        assertEquals(money("5"), result.tax());
        assertEquals(money("1051"), result.total());
    }

    @Test
    void sameNcpAcrossAgenciesIsSupportedAndEachFlowUsesItsOwnDestination() {
        pricing("FIXED", "100", "20");
        config.put(SCOPE + ".COMMISSION_ACCOUNT", "00003-333-01");
        config.put(SCOPE + ".TAX_ACCOUNT", "00001-444-01");
        config.put(SCOPE + ".LIAISON_ACCOUNT", "000999");
        var result = resolve("1000", "00002-222-01");
        var principal = result.allocations().getFirst().liaison().orElseThrow();
        var commission = result.allocations().get(1).liaison().orElseThrow();
        assertEquals("00001-000999-01", principal.sourceCredit().canonical());
        assertEquals("00002-000999-02", principal.destinationDebit().canonical());
        assertEquals("00003-000999-03", commission.destinationDebit().canonical());
        assertTrue(result.allocations().get(2).liaison().isEmpty());
        assertEquals(4, verified.size());
        assertEquals(List.of("00001", "00002", "00003"), resolvedBranches);
        assertEquals(principal.sourceCredit(), commission.sourceCredit());
    }

    @Test
    void missingOrInvalidParametersFailBeforeAnyBankLookup() {
        assertThrows(IllegalStateException.class, () -> resolve("1000", "00001-222-01"));
        pricing("PERCENT", "-1", "0");
        assertThrows(IllegalStateException.class, () -> resolve("1000", "00001-222-01"));
        pricing("NONE", "0", "0");
        assertThrows(IllegalStateException.class, () -> resolve("1000", "00002-222-01"));
        assertTrue(verified.isEmpty());
    }

    @Test
    void liaisonMustMatchRequestedAgencyAndNumber() {
        config.put(TARIFF + ".COMMISSION_MODE", "NONE");
        config.put(SCOPE + ".LIAISON_ACCOUNT", "000999");
        wrongBranch = true;
        assertThrows(IllegalStateException.class, () -> resolve("1000", "00002-222-01"));
        wrongBranch = false;
        wrongNumber = true;
        assertThrows(IllegalStateException.class, () -> resolve("1000", "00002-222-01"));
        assertTrue(verified.isEmpty());
    }

    @Test
    void oldAgencyConfigurationIsNotAFallbackAndFullReferencesAreRejected() {
        config.put(TARIFF + ".COMMISSION_MODE", "NONE");
        config.put(SCOPE + ".L.P.00001.S", "00001-000999-01");
        config.put(SCOPE + ".L.P.00004.D", "00004-000999-04");
        assertThrows(IllegalStateException.class, () -> resolve("1000", "00004-222-01"));
        config.put(SCOPE + ".LIAISON_ACCOUNT", "00001-000999-01");
        assertThrows(IllegalStateException.class, () -> resolve("1000", "00004-222-01"));
        assertTrue(resolvedBranches.isEmpty());
        assertTrue(verified.isEmpty());
    }

    @Test
    void sharedLiaisonNumberWorksForNewAgencyAndAllPositiveFlows() {
        pricing("FIXED", "100", "20");
        config.put(SCOPE + ".LIAISON_ACCOUNT", "000999");
        config.put(SCOPE + ".COMMISSION_ACCOUNT", "00004-333-01");
        config.put(SCOPE + ".TAX_ACCOUNT", "00005-444-01");
        var result = resolve("1000", "00004-222-01");
        assertEquals(List.of("00001", "00004", "00005"), resolvedBranches);
        assertEquals(3, result.allocations().size());
        assertEquals("00004-000999-04", result.allocations().getFirst().liaison().orElseThrow().destinationDebit().canonical());
        assertEquals("00005-000999-05", result.allocations().get(2).liaison().orElseThrow().destinationDebit().canonical());
        assertEquals(result.allocations().getFirst().liaison(), result.allocations().get(1).liaison());
    }

    @Test
    void unavailableLiaisonLookupCannotResolveInterAgencyPayment() {
        config.put(TARIFF + ".COMMISSION_MODE", "NONE");
        config.put(SCOPE + ".LIAISON_ACCOUNT", "000999");
        var unavailable = new PaymentFinancialParameterResolutionService(config::get,
                (i, c, a, id) -> fail("Verification must not run after failed liaison lookup"));
        assertThrows(IllegalStateException.class, () -> unavailable.resolve(BANK, "001", money("1000"),
                account("00001-111-01"), account("00004-222-01"), CORRELATION));
    }

    @Test
    void zeroRoundedFeesDoNotRequireFeeAccounts() {
        pricing("PERCENT", "0.01", "20");
        assertEquals(money("1"), resolve("1", "00001-222-01").total());
    }

    @Test
    void rejectsInvalidPrincipalAndDoesNotFallbackToAnotherCurrencyOrInstitution() {
        config.put(TARIFF + ".COMMISSION_MODE", "NONE");
        assertThrows(IllegalArgumentException.class, () -> resolve("1.1", "00001-222-01"));
        assertThrows(IllegalStateException.class, () -> service.resolve(BANK, "001",
                Money.of(BigDecimal.TEN, "EUR"), account("00001-111-01"),
                account("00001-222-01"), CORRELATION));
        assertThrows(IllegalStateException.class, () -> service.resolve(FinancialInstitutionCode.of("OTHER"),
                "001", money("100"), account("00001-111-01"), account("00001-222-01"), CORRELATION));
        assertTrue(verified.isEmpty());
    }

    @Test
    void anotherCurrencyUsesItsOwnCatalogAndMinorUnitPrecision() {
        config.put("FIN.BANK_CM.EUR.OP.001.COMMISSION_MODE", "FIXED");
        config.put("FIN.BANK_CM.EUR.OP.001.COMMISSION_VALUE", "1.235");
        config.put("FIN.BANK_CM.EUR.OP.001.TAX_RATE", "10");
        config.put("FIN.BANK_CM.EUR.COMMISSION_ACCOUNT", "00001-333-01");
        config.put("FIN.BANK_CM.EUR.TAX_ACCOUNT", "00001-444-01");
        var result = service.resolve(BANK, "001", Money.of(new BigDecimal("10.25"), "EUR"),
                account("00001-111-01"), account("00001-222-01"), CORRELATION);
        assertEquals(Money.of(new BigDecimal("11.61"), "EUR"), result.total());
    }

    @Test
    void bankFailureCannotReturnAResolvedContext() {
        config.put(TARIFF + ".COMMISSION_MODE", "NONE");
        var failing = new PaymentFinancialParameterResolutionService(config::get, (i, c, a, id) -> {
            throw new IllegalStateException("bank failure");
        });
        assertThrows(IllegalStateException.class, () -> failing.resolve(BANK, "001", money("1000"),
                account("00001-111-01"), account("00001-222-01"), CORRELATION));
    }

    private void pricing(String mode, String value, String tax) {
        config.put(TARIFF + ".COMMISSION_MODE", mode);
        config.put(TARIFF + ".COMMISSION_VALUE", value);
        config.put(TARIFF + ".TAX_RATE", tax);
    }

    private PaymentFinancialParameters resolve(String amount, String destination) {
        return service.resolve(BANK, "001", money(amount), account("00001-111-01"),
                account(destination), CORRELATION);
    }

    private static FinancialAccountReference account(String value) {
        return FinancialAccountReference.parse(value);
    }

    private static Money money(String value) {
        return Money.of(new BigDecimal(value), "XAF");
    }
}
