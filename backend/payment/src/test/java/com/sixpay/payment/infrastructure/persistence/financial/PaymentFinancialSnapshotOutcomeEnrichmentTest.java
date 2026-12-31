package com.sixpay.payment.infrastructure.persistence.financial;

import com.sixpay.payment.domain.model.PaymentId;
import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.payment.domain.model.PublicPaymentReference;
import com.sixpay.payment.domain.model.financial.FinancialEntryDirection;
import com.sixpay.sharedkernel.domain.valueobject.Money;
import java.math.BigDecimal;
import com.sixpay.payment.domain.model.financial.BankingEventDetails;
import com.sixpay.payment.domain.model.financial.FinancialSnapshotStatus;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEntrySnapshot;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEventSnapshot;
import com.sixpay.payment.infrastructure.persistence.PaymentPersistenceException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PaymentFinancialSnapshotOutcomeEnrichmentTest {
    @Mock PaymentFinancialEventSnapshotSpringDataRepository events;
    @Mock PaymentFinancialEntrySnapshotSpringDataRepository entries;
    @Mock PaymentFinancialSnapshotPersistenceMapper mapper;
    @Mock PaymentFinancialEventSnapshotJpaEntity entity;
    @Mock PaymentFinancialEventSnapshot snapshot;

    private final PaymentId paymentId =
            new PaymentId(UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"));
    private final UUID snapshotId =
            UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private final LocalDate dco = LocalDate.of(2026, 10, 19);
    private final Instant observedAt = Instant.parse("2026-11-06T03:31:34Z");

    private PaymentFinancialSnapshotPersistenceAdapter adapter() {
        return new PaymentFinancialSnapshotPersistenceAdapter(events, mapper, entries);
    }

    private void existingSnapshot() {
        when(events.findByPaymentId(paymentId.value())).thenReturn(Optional.of(entity));
        var frozen = PaymentFinancialEventSnapshot.draft(snapshotId, paymentId,
                PublicPaymentReference.of("PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV"),
                FinancialInstitutionCode.of("BANK_CM"), "00001-000111-01",
                "00001-000222-02", money("1000"), "v2", observedAt,
                new BankingEventDetails("787", null, "TECH", null, null,
                        null, null, null, null, "00001"));
        add(frozen, 1, FinancialEntryDirection.DEBIT, "00001-000111-01", "1000");
        add(frozen, 2, FinancialEntryDirection.CREDIT, "00001-000222-02", "1000");
        frozen.finalizeAt(observedAt);
        when(mapper.toDomain(entity)).thenReturn(frozen);
    }

    @Test
    void enrichesExistingEventAndBothEntriesWithoutRecreatingSnapshots() {
        existingSnapshot();
        when(events.enrichCompletedBankingOutcome(
                snapshotId, "000003", dco, LocalDate.of(2026, 11, 6)))
                .thenReturn(1);
        when(entries.enrichAccountingDate(snapshotId, dco)).thenReturn(2);

        adapter().enrichCompletedBankingOutcome(
                paymentId, "787/000003", dco, observedAt);

        verify(events).enrichCompletedBankingOutcome(
                snapshotId, "000003", dco, LocalDate.of(2026, 11, 6));
        verify(entries).enrichAccountingDate(snapshotId, dco);
        verify(events, never()).saveAndFlush(any());
    }

    @Test
    void rejectsConflictingBankOperationReference() {
        existingSnapshot();
        assertThrows(PaymentPersistenceException.class,
                () -> adapter().enrichCompletedBankingOutcome(
                        paymentId, "999/000003", dco, observedAt));
        verify(events, never()).enrichCompletedBankingOutcome(
                any(), any(), any(), any());
    }

    @Test
    void rejectsIncompleteOrConflictingEntryEnrichment() {
        existingSnapshot();
        when(events.enrichCompletedBankingOutcome(
                snapshotId, "000003", dco, LocalDate.of(2026, 11, 6)))
                .thenReturn(1);
        when(entries.enrichAccountingDate(snapshotId, dco)).thenReturn(1);

        assertThrows(PaymentPersistenceException.class,
                () -> adapter().enrichCompletedBankingOutcome(
                        paymentId, "787/000003", dco, observedAt));
    }

    @Test
    void enrichesAllTenEntriesOfFinalizedV2Snapshot() {
        var frozen = v2Snapshot();
        when(events.findByPaymentId(paymentId.value())).thenReturn(Optional.of(entity));
        when(mapper.toDomain(entity)).thenReturn(frozen);
        when(events.enrichCompletedBankingOutcome(
                snapshotId, "000003", dco, LocalDate.of(2026, 11, 6))).thenReturn(1);
        when(entries.enrichAccountingDate(snapshotId, dco)).thenReturn(10);

        adapter().enrichCompletedBankingOutcome(paymentId, "787/000003", dco, observedAt);

        verify(entries).enrichAccountingDate(snapshotId, dco);
        verify(events, never()).saveAndFlush(any());
    }

    @Test
    void rejectsPartialV2EnrichmentEvenWhenExactlyTwoRowsWereUpdated() {
        var frozen = v2Snapshot();
        when(events.findByPaymentId(paymentId.value())).thenReturn(Optional.of(entity));
        when(mapper.toDomain(entity)).thenReturn(frozen);
        when(events.enrichCompletedBankingOutcome(
                snapshotId, "000003", dco, LocalDate.of(2026, 11, 6))).thenReturn(1);
        when(entries.enrichAccountingDate(snapshotId, dco)).thenReturn(2);

        assertThrows(PaymentPersistenceException.class,
                () -> adapter().enrichCompletedBankingOutcome(
                        paymentId, "787/000003", dco, observedAt));
    }

    @Test
    void rejectsUnexpectedExtraV2Rows() {
        var frozen = v2Snapshot();
        when(events.findByPaymentId(paymentId.value())).thenReturn(Optional.of(entity));
        when(mapper.toDomain(entity)).thenReturn(frozen);
        when(events.enrichCompletedBankingOutcome(
                snapshotId, "000003", dco, LocalDate.of(2026, 11, 6))).thenReturn(1);
        when(entries.enrichAccountingDate(snapshotId, dco)).thenReturn(11);

        assertThrows(PaymentPersistenceException.class,
                () -> adapter().enrichCompletedBankingOutcome(
                        paymentId, "787/000003", dco, observedAt));
    }

    @Test
    void rejectsUnsupportedSnapshotVersionBeforeUpdatingBankingFacts() {
        when(events.findByPaymentId(paymentId.value())).thenReturn(Optional.of(entity));
        when(mapper.toDomain(entity)).thenReturn(snapshot);
        when(snapshot.status()).thenReturn(FinancialSnapshotStatus.FINALIZED);
        when(snapshot.snapshotVersion()).thenReturn("v999");
        when(snapshot.entries()).thenReturn(List.of(mock(PaymentFinancialEntrySnapshot.class),
                mock(PaymentFinancialEntrySnapshot.class)));

        assertThrows(PaymentPersistenceException.class,
                () -> adapter().enrichCompletedBankingOutcome(
                        paymentId, "787/000003", dco, observedAt));
        verify(events, never()).enrichCompletedBankingOutcome(any(), any(), any(), any());
        verifyNoInteractions(entries);
    }

    @Test
    void rejectsLegacySnapshotBeforeUpdatingBankingFactsForTwoOrThreeEntries() {
        when(events.findByPaymentId(paymentId.value())).thenReturn(Optional.of(entity));
        when(mapper.toDomain(entity)).thenReturn(snapshot);
        when(snapshot.status()).thenReturn(FinancialSnapshotStatus.FINALIZED);
        when(snapshot.snapshotVersion()).thenReturn("v1");
        for (int count : List.of(2, 3)) {
            var legacyEntries = java.util.stream.IntStream.range(0, count)
                    .mapToObj(i -> mock(PaymentFinancialEntrySnapshot.class)).toList();
            when(snapshot.entries()).thenReturn(legacyEntries);
            assertThrows(PaymentPersistenceException.class,
                    () -> adapter().enrichCompletedBankingOutcome(
                            paymentId, "787/000003", dco, observedAt));
        }
        verify(events, never()).enrichCompletedBankingOutcome(any(), any(), any(), any());
        verifyNoInteractions(entries);
    }

    private PaymentFinancialEventSnapshot v2Snapshot() {
        var frozen = PaymentFinancialEventSnapshot.draft(snapshotId, paymentId,
                PublicPaymentReference.of("PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV"),
                FinancialInstitutionCode.of("BANK_CM"), "00001-000111-01",
                "00002-000222-02", money("1000"), "v2", observedAt,
                new BankingEventDetails("787", null, "TECH", null, null,
                        null, null, null, null, "00001"));
        add(frozen, 1, FinancialEntryDirection.DEBIT, "00001-000111-01", "1120");
        add(frozen, 2, FinancialEntryDirection.CREDIT, "00001-009999-01", "1000");
        add(frozen, 3, FinancialEntryDirection.DEBIT, "00002-009999-02", "1000");
        add(frozen, 4, FinancialEntryDirection.CREDIT, "00002-000222-02", "1000");
        add(frozen, 5, FinancialEntryDirection.CREDIT, "00001-009999-01", "100");
        add(frozen, 6, FinancialEntryDirection.DEBIT, "00002-009999-02", "100");
        add(frozen, 7, FinancialEntryDirection.CREDIT, "00002-000333-03", "100");
        add(frozen, 8, FinancialEntryDirection.CREDIT, "00001-009999-01", "20");
        add(frozen, 9, FinancialEntryDirection.DEBIT, "00002-009999-02", "20");
        add(frozen, 10, FinancialEntryDirection.CREDIT, "00002-000444-04", "20");
        frozen.finalizeAt(observedAt);
        return frozen;
    }

    private void add(PaymentFinancialEventSnapshot frozen, int sequence,
                     FinancialEntryDirection direction, String account, String amount) {
        frozen.addEntry(new PaymentFinancialEntrySnapshot(new UUID(0, sequence),
                sequence, direction, account, money(amount), observedAt));
    }

    private static Money money(String value) {
        return Money.of(new BigDecimal(value), "XAF");
    }
}
