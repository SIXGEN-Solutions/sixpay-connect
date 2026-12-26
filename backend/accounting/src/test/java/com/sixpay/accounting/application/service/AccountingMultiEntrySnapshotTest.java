package com.sixpay.accounting.application.service;

import com.sixpay.accounting.application.port.output.AccountingCandidateProjectionRepository;
import com.sixpay.accounting.domain.model.*;
import com.sixpay.accounting.domain.policy.AccountingSelectionWindow;
import com.sixpay.accounting.events.PaymentT0FinalizedForAccounting;
import com.sixpay.accounting.events.PaymentT0FinalizedForAccounting.Entry;
import com.sixpay.accounting.infrastructure.accountingapi.mapper.AccountingApiMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AccountingMultiEntrySnapshotTest {
    private static final Instant T0 = Instant.parse("2026-12-26T14:00:00Z");
    private static final LocalDate DATE = LocalDate.of(2026, 12, 26);
    private static final Currency XAF = Currency.getInstance("XAF");
    private static final String DEBTOR = "00001-000111-01";
    private static final UUID PAYMENT = new UUID(0, 100);
    private static final UUID SNAPSHOT = new UUID(0, 101);

    @Test
    void allEightAgencyCombinationsReachT1WithoutLosingOrMergingEntries() {
        for (int mask = 0; mask < 8; mask++) {
            var event = event(UUID.randomUUID(), mask, 3);
            var candidate = candidate(event);
            var projection = AccountingCandidateProjection.from(event, T0);
            var item = AccountingBatchItem.from(candidate);
            var key = new AccountingBatchIdempotencyKeyFactory().create("LRB", DATE, List.of(candidate));
            assertEquals(key, new AccountingBatchIdempotencyKeyFactory()
                    .createFromProjections("LRB", DATE, List.of(projection)));
            var batch = new AccountingBatch(AccountingBatchId.newId(), key, DATE, "LRB", T0,
                    AccountingBatchStatus.NOT_COMPLETED, List.of(item));
            var request = new AccountingApiMapper().toRequest(batch);
            var mapped = request.items().getFirst().entries();
            assertEquals(4 + 2 * Integer.bitCount(mask), mapped.size());
            assertEquals(event.financialSnapshotId(), request.items().getFirst().financialSnapshotId());
            assertEquals("BANK-REF", request.items().getFirst().t0BankReference());
            assertEquals(event.entries().size(), projection.entries().size());
            assertEquals(0, item.amount().compareTo(new BigDecimal("100000")));
            assertEquals(0, mapped.getFirst().amount().compareTo(new BigDecimal("101789")));
            for (int i = 0; i < mapped.size(); i++) {
                var source = event.entries().get(i);
                var wire = mapped.get(i);
                var copy = item.entries().get(i);
                assertEquals(source.entrySnapshotId(), copy.entrySnapshotId());
                assertEquals(source.sequence(), wire.sequence());
                assertEquals(source.accountReference(), wire.account().age() + "-" + wire.account().ncp()
                        + "-" + wire.account().clc());
                assertEquals(source.amount(), wire.amount());
                assertEquals("950", wire.currency());
                assertEquals("DEBIT".equals(source.direction()) ? "D" : "C", wire.direction());
            }
            assertEquals(item.entries(), item.withStatus(AccountingBatchItemStatus.COMPLETED).entries());
        }
    }

    @Test
    void freeAndCommissionOnlySnapshotsRetainExpectedCardinality() {
        assertEquals(2, event(UUID.randomUUID(), 0, 1).entries().size());
        assertEquals(4, event(UUID.randomUUID(), 1, 1).entries().size());
        assertEquals(3, event(UUID.randomUUID(), 0, 2).entries().size());
        assertEquals(7, event(UUID.randomUUID(), 3, 2).entries().size());
    }

    @Test
    void rejectsCorruptionBeforeProjectionOrBatch() {
        var valid = event(UUID.randomUUID(), 7, 3);
        var missing = new ArrayList<>(valid.entries());
        missing.removeLast();
        assertThrows(IllegalArgumentException.class, () -> copy(valid, UUID.randomUUID(), missing));
        var wrongAmount = new ArrayList<>(valid.entries());
        var first = wrongAmount.getFirst();
        wrongAmount.set(0, entry(first.entrySnapshotId(), 1, "DEBIT", DEBTOR, "100000", XAF));
        assertThrows(IllegalArgumentException.class, () -> copy(valid, UUID.randomUUID(), wrongAmount));
        var duplicate = new ArrayList<>(valid.entries());
        var second = duplicate.get(1);
        duplicate.set(1, new Entry(first.entrySnapshotId(), second.sequence(), second.direction(),
                second.accountReference(), second.amount(), XAF, T0));
        assertThrows(IllegalArgumentException.class, () -> copy(valid, UUID.randomUUID(), duplicate));
        var wrongCurrency = new ArrayList<>(valid.entries());
        wrongCurrency.set(1, new Entry(second.entrySnapshotId(), second.sequence(), second.direction(),
                second.accountReference(), second.amount(), Currency.getInstance("USD"), T0));
        assertThrows(IllegalArgumentException.class, () -> copy(valid, UUID.randomUUID(), wrongCurrency));
        var wrongSequence = new ArrayList<>(valid.entries());
        Collections.swap(wrongSequence, 1, 2);
        assertThrows(IllegalArgumentException.class, () -> copy(valid, UUID.randomUUID(), wrongSequence));
        var wrongLiaison = new ArrayList<>(valid.entries());
        var liaison = wrongLiaison.get(2);
        wrongLiaison.set(2, new Entry(liaison.entrySnapshotId(), liaison.sequence(), liaison.direction(),
                "00009-000999-01", liaison.amount(), XAF, T0));
        assertThrows(IllegalArgumentException.class, () -> copy(valid, UUID.randomUUID(), wrongLiaison));
        var tooMany = new ArrayList<>(valid.entries());
        tooMany.add(entry(new UUID(0, 11), 11, "CREDIT", "00001-000123-01", "1", XAF));
        assertThrows(IllegalArgumentException.class, () -> copy(valid, UUID.randomUUID(), tooMany));
    }

    @Test
    void v2ReplayConvergesOnlyOnIdenticalFrozenFacts() {
        var repo = new MemoryRepository();
        var service = new AccountingCandidateProjectionService(repo, Clock.fixed(T0, ZoneOffset.UTC));
        var original = event(UUID.randomUUID(), 0, 3);
        var first = service.project(original);
        assertSame(first, service.project(original));
        assertSame(first, service.project(copy(original, UUID.randomUUID(), original.entries())));
        var altered = new ArrayList<>(original.entries());
        var fee = altered.get(2);
        altered.set(2, new Entry(fee.entrySnapshotId(), fee.sequence(), fee.direction(),
                "00001-000777-01", fee.amount(), fee.currency(), fee.createdAt()));
        // The altered ledger is itself balanced, but it is not the original frozen snapshot.
        assertThrows(IllegalStateException.class,
                () -> service.project(copy(original, original.eventId(), altered)));
        assertThrows(IllegalStateException.class,
                () -> service.project(copy(original, UUID.randomUUID(), altered)));
        var scaled = original.entries().stream().map(x -> new Entry(x.entrySnapshotId(), x.sequence(),
                x.direction(), x.accountReference(), x.amount().setScale(4), x.currency(), x.createdAt())).toList();
        assertSame(first, service.project(copy(original, UUID.randomUUID(), scaled)));
        assertEquals(1, repo.saved.size());
    }

    @Test
    void legacyContractStillRejectsMoreThanTwoEntries() {
        var v2 = event(UUID.randomUUID(), 0, 3);
        assertThrows(IllegalArgumentException.class, () -> create(v2.eventId(), "v1",
                v2.creditorAccountReference(), v2.entries()));
        var v1 = event(UUID.randomUUID(), 0, 1);
        assertEquals(2, create(v1.eventId(), "v1", v1.creditorAccountReference(), v1.entries()).entries().size());
    }

    private static AccountingPaymentCandidate candidate(PaymentT0FinalizedForAccounting event) {
        var status = new TresorPayPaymentStatusEvidence("PAY-V2", "TX", "COMPLETED", "BANK_TRANSFER",
                "BANK-REF", true, true, T0, null, T0, "PAY-V2", "corr");
        return new AccountingPaymentCandidate(event.paymentId(), event.publicPaymentReference(),
                event.partnerId(), event.financialInstitutionCode(), event.financialSnapshotId(),
                event.financialSnapshotVersion(), event.financialSnapshotFinalizedAt(),
                event.debtorAccountReference(), event.creditorAccountReference(), event.amount(),
                event.currency(), event.paymentOccurredAt(), DATE, event.bankReference(), status,
                event.entries().stream().map(x -> new AccountingPaymentCandidate.FrozenEntry(
                        x.entrySnapshotId(), x.sequence(), x.direction(), x.accountReference(),
                        x.amount(), x.currency(), x.createdAt())).toList());
    }

    private static PaymentT0FinalizedForAccounting event(UUID eventId, int mask, int count) {
        var entries = new ArrayList<Entry>();
        String[] amounts = {"100000", "1500", "289"};
        String[] destination = new String[count];
        for (int i = 0; i < count; i++) {
            destination[i] = ((mask & (1 << i)) != 0 ? "00002" : "00001") + "-00022" + i + "-01";
        }
        add(entries, "DEBIT", DEBTOR, count == 1 ? "100000" : count == 2 ? "101500" : "101789");
        for (int i = 0; i < count; i++) {
            if ((mask & (1 << i)) != 0) {
                add(entries, "CREDIT", "00001-000999-01", amounts[i]);
                add(entries, "DEBIT", "00002-000999-01", amounts[i]);
            }
            add(entries, "CREDIT", destination[i], amounts[i]);
        }
        return create(eventId, "v2", destination[0], entries);
    }

    private static PaymentT0FinalizedForAccounting copy(PaymentT0FinalizedForAccounting original,
                                                         UUID eventId, List<Entry> entries) {
        return create(eventId, original.financialSnapshotVersion(), original.creditorAccountReference(), entries);
    }

    private static PaymentT0FinalizedForAccounting create(UUID eventId, String version, String cut, List<Entry> entries) {
        return new PaymentT0FinalizedForAccounting(eventId, T0, 1, PAYMENT, "PAY-V2", "PARTNER", "LRB",
                "POSTED_PENDING_TFJ", "COMPLETED", "BANK-REF", T0, DATE, SNAPSHOT, version,
                T0, DEBTOR, cut, new BigDecimal("100000"), XAF, T0, entries);
    }

    private static void add(List<Entry> entries, String direction, String account, String amount) {
        int sequence = entries.size() + 1;
        entries.add(entry(new UUID(0, sequence), sequence, direction, account, amount, XAF));
    }

    private static Entry entry(UUID id, int sequence, String direction, String account, String amount, Currency currency) {
        return new Entry(id, sequence, direction, account, new BigDecimal(amount), currency, T0);
    }

    private static final class MemoryRepository implements AccountingCandidateProjectionRepository {
        private final List<AccountingCandidateProjection> saved = new ArrayList<>();
        public Optional<AccountingCandidateProjection> findByEventId(UUID id) {
            return saved.stream().filter(c -> c.eventId().equals(id)).findFirst();
        }
        public Optional<AccountingCandidateProjection> findByBusinessIdentity(UUID payment, UUID snapshot) {
            return saved.stream().filter(c -> c.paymentId().equals(payment)
                    && c.financialSnapshotId().equals(snapshot)).findFirst();
        }
        public AccountingCandidateProjection save(AccountingCandidateProjection p) { saved.add(p); return p; }
        public List<AccountingCandidateProjection> findEligibleUnbatched(AccountingSelectionWindow w) { return List.of(); }
        public List<AccountingCandidateProjection> findUnbatchedForVerification(AccountingSelectionWindow w) { return List.of(); }
        public void recordTresorPayEvidence(UUID p, TresorPayPaymentStatusEvidence evidence) { }
        public void assignToBatch(UUID p, UUID batch) { }
    }
}
