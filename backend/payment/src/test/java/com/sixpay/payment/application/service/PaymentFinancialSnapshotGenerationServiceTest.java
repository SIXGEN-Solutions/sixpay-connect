package com.sixpay.payment.application.service;

import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.payment.domain.model.PaymentId;
import com.sixpay.payment.domain.model.PublicPaymentReference;
import com.sixpay.payment.domain.model.financial.FinancialAccountReference;
import com.sixpay.payment.domain.model.financial.FinancialEntryDirection;
import com.sixpay.payment.domain.model.financial.FinancialSnapshotStatus;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEntrySnapshot;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEventSnapshot;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.Allocation;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.CommissionMode;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.Flow;
import com.sixpay.payment.domain.model.financial.PaymentFinancialParameters.LiaisonPair;
import com.sixpay.sharedkernel.domain.valueobject.Money;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class PaymentFinancialSnapshotGenerationServiceTest {
    private static final Instant T0 = Instant.parse("2026-12-26T14:00:00Z");
    private static final FinancialInstitutionCode BANK = FinancialInstitutionCode.of("BANK_CM");
    private static final FinancialAccountReference DEBTOR = account("00001-000111-01");
    private static final PaymentId PAYMENT = new PaymentId(new UUID(0, 100));
    private static final PublicPaymentReference REFERENCE =
            PublicPaymentReference.of("PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV");

    @Test
    void frozenAuthorizationBindsTtcAndRejectsDifferentBankCurrencyOrTreasury() {
        var generated = generate(List.of(
                allocation(Flow.PRINCIPAL, "100000", 0, true),
                allocation(Flow.COMMISSION, "1500", 1, true),
                allocation(Flow.TAX, "289", 2, true)), CommissionMode.PERCENT);
        var snapshot = generated.snapshot();
        var treasury = new com.sixpay.payment.domain.model.TreasuryAccountReference(
                BANK, "CUT", snapshot.creditorAccountReference(), "****", "v1");
        var auth = com.sixpay.payment.domain.model.financial.FinancialAuthorizationContext.from(
                snapshot, generated.parameters(), treasury, "001");
        assertEquals(money("100000"), auth.principal());
        assertEquals(money("1500"), auth.commission());
        assertEquals(money("289"), auth.tax());
        assertEquals(money("101789"), auth.total());
        assertEquals(snapshot.snapshotId(), auth.snapshotId());
        auth.requireSnapshot(snapshot);
        assertThrows(IllegalArgumentException.class, () ->
                com.sixpay.payment.domain.model.financial.FinancialAuthorizationContext.from(
                        snapshot, generated.parameters(), treasury, "950"));
        var differentCut = new com.sixpay.payment.domain.model.TreasuryAccountReference(
                BANK, "CUT", "00009-000999-01", "****", "v1");
        assertThrows(IllegalStateException.class, () ->
                com.sixpay.payment.domain.model.financial.FinancialAuthorizationContext.from(
                        snapshot, generated.parameters(), differentCut, "001"));
    }

    @Test
    void allEightBranchCombinationsAreBalancedAndKeepPrincipalFeesAndTaxSeparate() {
        for (int mask = 0; mask < 8; mask++) {
            var allocations = List.of(
                    allocation(Flow.PRINCIPAL, "100000", 0, (mask & 1) != 0),
                    allocation(Flow.COMMISSION, "1500", 1, (mask & 2) != 0),
                    allocation(Flow.TAX, "289", 2, (mask & 4) != 0));
            var result = generate(allocations, CommissionMode.PERCENT);
            var snapshot = result.snapshot();
            assertEquals("v2", snapshot.snapshotVersion());
            assertEquals(FinancialSnapshotStatus.FINALIZED, snapshot.status());
            assertEquals(money("100000"), snapshot.requestedAmount());
            assertEquals(money("101789"), snapshot.entries().getFirst().amount());
            assertEquals(DEBTOR.canonical(), snapshot.entries().getFirst().accountReference());
            assertEquals(FinancialEntryDirection.DEBIT, snapshot.entries().getFirst().direction());
            assertEquals(4 + 2 * Integer.bitCount(mask), snapshot.entries().size());
            int cursor = 1;
            for (var allocation : allocations) {
                if (allocation.liaison().isPresent()) {
                    var pair = allocation.liaison().orElseThrow();
                    assertEntry(snapshot.entries().get(cursor++), FinancialEntryDirection.CREDIT,
                            pair.sourceCredit(), allocation.amount());
                    assertEntry(snapshot.entries().get(cursor++), FinancialEntryDirection.DEBIT,
                            pair.destinationDebit(), allocation.amount());
                }
                assertEntry(snapshot.entries().get(cursor++), FinancialEntryDirection.CREDIT,
                        allocation.destination(), allocation.amount());
            }
            assertEquals(snapshot.entries().size(), cursor);
            assertBalanced(snapshot);
        }
    }

    @Test
    void freePaymentsHaveTwoOrFourEntriesDependingOnTreasuryAgency() {
        for (boolean cross : List.of(false, true)) {
            var result = generate(List.of(allocation(Flow.PRINCIPAL, "1000", 0, cross)),
                    CommissionMode.NONE);
            assertEquals(cross ? 4 : 2, result.snapshot().entries().size());
            assertEquals(money("1000"), result.snapshot().entries().getFirst().amount());
            assertBalanced(result.snapshot());
        }
    }

    @Test
    void commissionWithoutTaxHasNoTaxEntries() {
        var result = generate(List.of(allocation(Flow.PRINCIPAL, "1000", 0, false),
                allocation(Flow.COMMISSION, "100", 1, true)), CommissionMode.FIXED);
        assertEquals(5, result.snapshot().entries().size());
        assertEquals(money("1100"), result.snapshot().entries().getFirst().amount());
        assertBalanced(result.snapshot());
    }

    @Test
    void canonicalFlowOrderingAndSharedLiaisonAccountsDoNotMergeEntries() {
        var principal = allocation(Flow.PRINCIPAL, "1000", 0, true);
        var commission = allocation(Flow.COMMISSION, "100", 1, true);
        var tax = allocation(Flow.TAX, "20", 2, true);
        var result = generate(List.of(principal, tax, commission), CommissionMode.FIXED);
        var entries = result.snapshot().entries();
        assertEquals(10, entries.size());
        assertEquals(money("100"), entries.get(4).amount());
        assertEquals(money("20"), entries.get(7).amount());
        assertEquals(entries.get(1).accountReference(), entries.get(4).accountReference());
        assertEquals(entries.get(4).accountReference(), entries.get(7).accountReference());
        assertBalanced(result.snapshot());
    }

    @Test
    void generationUsesFrozenAmountsAndLeavesProviderFactsUnspecified() {
        var result = generate(List.of(allocation(Flow.PRINCIPAL, "1000", 0, false),
                allocation(Flow.COMMISSION, "77", 1, false)), CommissionMode.FIXED);
        var snapshot = result.snapshot();
        assertEquals(money("1077"), snapshot.entries().getFirst().amount());
        assertEquals("001", snapshot.bankingDetails().operationCode());
        assertEquals("TECH", snapshot.bankingDetails().technicalUser());
        assertNull(snapshot.bankingDetails().bankEventNumber());
        assertNull(snapshot.bankingDetails().accountingDate());
        assertNull(snapshot.bankingDetails().nature());
        assertNull(snapshot.bankingDetails().debitAmount());
        assertNull(snapshot.bankingDetails().creditAmount());
        assertNull(snapshot.entries().getFirst().bankingDetails().devc());
        assertEquals("00001", snapshot.entries().getFirst().bankingDetails().age());
        assertEquals("000111", snapshot.entries().getFirst().bankingDetails().ncp());
        assertEquals("01", snapshot.entries().getFirst().bankingDetails().clc());
        assertEquals("1", snapshot.entries().getFirst().bankingDetails().mvti());
        assertThrows(IllegalStateException.class, () -> snapshot.addEntry(snapshot.entries().getFirst()));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.entries().clear());
        assertEquals(money("77"), result.parameters().commission());
    }

    @Test
    void paymentFactsConflictIsRejectedBeforeAnyIdentifierIsAllocated() {
        var allocations = List.of(allocation(Flow.PRINCIPAL, "1000", 0, false));
        var parameters = parameters(allocations, CommissionMode.NONE);
        var facts = facts(allocations);
        var calls = new AtomicLong();
        var service = new PaymentFinancialSnapshotGenerationService(() -> new UUID(0, calls.incrementAndGet()));
        for (var wrong : List.of(
                new PaymentFinancialSnapshotGenerationService.PaymentFacts(PAYMENT, REFERENCE,
                        FinancialInstitutionCode.of("OTHER"), "001", facts.principal(), DEBTOR, facts.treasury()),
                new PaymentFinancialSnapshotGenerationService.PaymentFacts(PAYMENT, REFERENCE,
                        BANK, "002", facts.principal(), DEBTOR, facts.treasury()),
                new PaymentFinancialSnapshotGenerationService.PaymentFacts(PAYMENT, REFERENCE,
                        BANK, "001", money("999"), DEBTOR, facts.treasury()),
                new PaymentFinancialSnapshotGenerationService.PaymentFacts(PAYMENT, REFERENCE,
                        BANK, "001", facts.principal(), account("00001-000999-01"), facts.treasury()),
                new PaymentFinancialSnapshotGenerationService.PaymentFacts(PAYMENT, REFERENCE,
                        BANK, "001", facts.principal(), DEBTOR, account("00001-000999-01")))) {
            assertThrows(IllegalArgumentException.class, () -> service.generate(wrong, parameters, "TECH", T0));
        }
        assertEquals(0, calls.get());
    }

    @Test
    void inconsistentFeeAllocationsAreRejected() {
        var principal = allocation(Flow.PRINCIPAL, "1000", 0, false);
        var commission = allocation(Flow.COMMISSION, "100", 1, false);
        var tax = allocation(Flow.TAX, "20", 2, false);
        assertThrows(IllegalArgumentException.class,
                () -> generate(List.of(principal, commission), CommissionMode.NONE));
        assertThrows(IllegalArgumentException.class,
                () -> generate(List.of(principal, tax), CommissionMode.FIXED));
    }

    @Test
    void v2ReconstitutionRejectsCorruptLedgerButAcceptsUnchangedSnapshot() {
        var snapshot = generate(List.of(allocation(Flow.PRINCIPAL, "1000", 0, true)),
                CommissionMode.NONE).snapshot();
        assertTrue(snapshot.sameSnapshot(reconstitute(snapshot, snapshot.entries())));
        var missing = new ArrayList<>(snapshot.entries());
        missing.removeLast();
        assertThrows(IllegalArgumentException.class, () -> reconstitute(snapshot, missing));
        var wrong = new ArrayList<>(snapshot.entries());
        var first = wrong.getFirst();
        wrong.set(0, new PaymentFinancialEntrySnapshot(first.entrySnapshotId(),
                1, first.direction(), first.accountReference(), money("999"), T0));
        assertThrows(IllegalArgumentException.class, () -> reconstitute(snapshot, wrong));
        var wrongBranch = new ArrayList<>(snapshot.entries());
        var debit = wrongBranch.get(2);
        wrongBranch.set(2, new PaymentFinancialEntrySnapshot(debit.entrySnapshotId(), 3,
                debit.direction(), "00003-000999-01", debit.amount(), T0));
        assertThrows(IllegalArgumentException.class, () -> reconstitute(snapshot, wrongBranch));
    }

    @Test
    void incompleteV2DraftCannotFinalizeAndV1CompatibilityIsUnchanged() {
        var facts = facts(List.of(allocation(Flow.PRINCIPAL, "1000", 0, false)));
        var v2 = PaymentFinancialEventSnapshot.draft(new UUID(0, 1), PAYMENT, REFERENCE,
                BANK, DEBTOR.canonical(), facts.treasury().canonical(), facts.principal(), "v2", T0);
        var entry = new PaymentFinancialEntrySnapshot(new UUID(0, 2), 1, FinancialEntryDirection.DEBIT,
                DEBTOR.canonical(), money("1000"), T0);
        v2.addEntry(entry);
        assertThrows(IllegalStateException.class, () -> v2.finalizeAt(T0));
        assertEquals(FinancialSnapshotStatus.DRAFT, v2.status());
        var v1 = PaymentFinancialEventSnapshot.draft(new UUID(0, 3), PAYMENT, REFERENCE,
                BANK, "legacy-debtor", "legacy-creditor", money("1000"), "v1", T0);
        v1.addEntry(new PaymentFinancialEntrySnapshot(new UUID(0, 4), 1,
                FinancialEntryDirection.DEBIT, "legacy-debtor", money("1000"), T0));
        v1.addEntry(new PaymentFinancialEntrySnapshot(new UUID(0, 5), 2,
                FinancialEntryDirection.CREDIT, "legacy-creditor", money("1000"), T0));
        v1.finalizeAt(T0);
        assertEquals(FinancialSnapshotStatus.FINALIZED, v1.status());
    }

    private static PaymentFinancialEventSnapshot reconstitute(PaymentFinancialEventSnapshot s,
                                                              List<PaymentFinancialEntrySnapshot> entries) {
        return PaymentFinancialEventSnapshot.reconstitute(s.snapshotId(), s.paymentId(),
                s.publicPaymentReference(), s.financialInstitutionCode(), s.debtorAccountReference(),
                s.creditorAccountReference(), s.requestedAmount(), s.snapshotVersion(), s.status(),
                s.createdAt(), s.finalizedAt().orElseThrow(), entries, s.bankingDetails());
    }

    private static void assertBalanced(PaymentFinancialEventSnapshot snapshot) {
        var branchBalances = new HashMap<String, BigDecimal>();
        var ids = new HashSet<UUID>();
        BigDecimal balance = BigDecimal.ZERO;
        for (int i = 0; i < snapshot.entries().size(); i++) {
            var entry = snapshot.entries().get(i);
            assertEquals(i + 1, entry.sequence());
            assertTrue(ids.add(entry.entrySnapshotId()));
            var signed = entry.direction() == FinancialEntryDirection.DEBIT
                    ? entry.amount().amount() : entry.amount().amount().negate();
            balance = balance.add(signed);
            branchBalances.merge(account(entry.accountReference()).branch(), signed, BigDecimal::add);
        }
        assertEquals(0, balance.signum());
        // Liaison legs balance the ledger in each participating agency, not only globally.
        assertTrue(branchBalances.values().stream().allMatch(v -> v.signum() == 0));
    }

    private static void assertEntry(PaymentFinancialEntrySnapshot entry, FinancialEntryDirection direction,
                                    FinancialAccountReference account, Money amount) {
        assertEquals(direction, entry.direction());
        assertEquals(account.canonical(), entry.accountReference());
        assertEquals(amount, entry.amount());
    }

    private static Allocation allocation(Flow flow, String amount, int ordinal, boolean cross) {
        String branch = cross ? "0000" + (ordinal + 2) : "00001";
        var destination = account(branch + "-00022" + ordinal + "-01");
        Optional<LiaisonPair> liaison = cross
                ? Optional.of(new LiaisonPair(account("00001-000999-01"), account(branch + "-000999-01")))
                : Optional.empty();
        return new Allocation(flow, money(amount), destination, liaison);
    }

    private static PaymentFinancialParameters parameters(List<Allocation> allocations, CommissionMode mode) {
        var commission = allocations.stream().filter(a -> a.flow() == Flow.COMMISSION)
                .map(a -> a.amount().amount()).findFirst().orElse(BigDecimal.ZERO);
        var tax = allocations.stream().filter(a -> a.flow() == Flow.TAX)
                .map(a -> a.amount().amount()).findFirst().orElse(BigDecimal.ZERO);
        BigDecimal value = switch (mode) {
            case NONE -> BigDecimal.ZERO;
            case FIXED -> commission;
            case PERCENT -> new BigDecimal("1.5");
        };
        BigDecimal rate = tax.signum() == 0 ? BigDecimal.ZERO
                : tax.compareTo(new BigDecimal("289")) == 0 ? new BigDecimal("19.25") : new BigDecimal("20");
        return new PaymentFinancialParameters(BANK, "001", DEBTOR, allocations.getFirst().amount(),
                mode, value, rate, allocations);
    }

    private static PaymentFinancialSnapshotGenerationService.PaymentFacts facts(List<Allocation> allocations) {
        return new PaymentFinancialSnapshotGenerationService.PaymentFacts(PAYMENT, REFERENCE, BANK, "001",
                allocations.getFirst().amount(), DEBTOR, allocations.getFirst().destination());
    }

    private static PaymentFinancialSnapshotGenerationService.GeneratedSnapshot generate(List<Allocation> allocations,
                                                                                     CommissionMode mode) {
        var ids = new AtomicLong();
        return new PaymentFinancialSnapshotGenerationService(() -> new UUID(0, ids.incrementAndGet()))
                .generate(facts(allocations), parameters(allocations, mode), "TECH", T0);
    }

    private static FinancialAccountReference account(String value) {
        return FinancialAccountReference.parse(value);
    }

    private static Money money(String amount) {
        return Money.of(new BigDecimal(amount), "XAF");
    }
}
