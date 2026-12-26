package com.sixpay.payment.infrastructure.banking.amplitude.posting.mapper;

import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.payment.domain.model.PaymentId;
import com.sixpay.payment.domain.model.PublicPaymentReference;
import com.sixpay.payment.domain.model.financial.FinancialEntryDirection;
import com.sixpay.payment.domain.model.financial.BankingEventDetails;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEntrySnapshot;
import com.sixpay.payment.domain.model.financial.PaymentFinancialEventSnapshot;
import com.sixpay.payment.infrastructure.banking.amplitude.posting.dto.AmplitudePaymentEventRequest;
import com.sixpay.sharedkernel.domain.valueobject.Money;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AmplitudePaymentEventMapperTest {

    private static final Instant T0 =
            Instant.parse("2026-09-06T18:00:00Z");

    private final AmplitudePaymentEventMapper mapper =
            new AmplitudePaymentEventMapper();

    @Test
    void mapsFinalizedSnapshotToReducedAmplitudePaymentEvent() {
        AmplitudePaymentEventRequest request =
                mapper.toRequest(
                        finalizedSnapshot(),
                        context()
                );

        assertEquals(
                "PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV",
                request.paymentReference()
        );
        assertEquals("v1", request.snapshotVersion());

        assertEquals(
                "VIRPAY",
                request.providerEvent().nature()
        );
        assertEquals(
                "001",
                request.providerEvent().currency()
        );
        assertEquals(
                "XAF",
                finalizedSnapshot()
                        .requestedAmount()
                        .currency()
                        .getCurrencyCode()
        );
        assertEquals(
                "00001-12345678901-42",
                request.providerEvent().debtorAccountReference()
        );
        assertEquals(
                "00001-99999999999-17",
                request.providerEvent().creditorAccountReference()
        );
        assertEquals("PAIEMENT/PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV",
                request.providerEvent().label());

        assertEquals(0, new BigDecimal("1000.00")
                .compareTo(request.providerEvent().debitAmount()));
        assertEquals(request.providerEvent().debitAmount(),
                request.providerEvent().creditAmount());
    }

    @Test
    void rejectsDraftSnapshot() {
        PaymentFinancialEventSnapshot snapshot =
                draftSnapshot();

        snapshot.addEntry(
                entry(
                        "11111111-1111-4111-8111-111111111111",
                        1,
                        FinancialEntryDirection.DEBIT,
                        "00001-12345678901-42"
                )
        );
        snapshot.addEntry(
                entry(
                        "22222222-2222-4222-8222-222222222222",
                        2,
                        FinancialEntryDirection.CREDIT,
                        "00001-99999999999-17"
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> mapper.toRequest(snapshot, context())
        );
    }

    @Test
    void rejectsNonApprovedNature() {
        AmplitudePaymentEventMappingContext invalid =
                new AmplitudePaymentEventMappingContext("PAY", "OTHER", "SIXPAY", T0.plusSeconds(2));

        assertThrows(
                IllegalArgumentException.class,
                () -> mapper.toRequest(
                        finalizedSnapshot(),
                        invalid
                )
        );
    }

    @Test
    void rejectsAccountOutsideAgeNcpClcFormat() {
        PaymentFinancialEventSnapshot snapshot =
                PaymentFinancialEventSnapshot.draft(
                        UUID.fromString(
                                "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
                        ),
                        new PaymentId(
                                UUID.fromString(
                                        "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
                                )
                        ),
                        PublicPaymentReference.of(
                                "PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV"
                        ),
                        FinancialInstitutionCode.of("LRB"),
                        "debtor-ref",
                        "00001-99999999999-17",
                        money(),
                        "v1",
                        T0
                );

        snapshot.addEntry(
                entry(
                        "11111111-1111-4111-8111-111111111111",
                        1,
                        FinancialEntryDirection.DEBIT,
                        "debtor-ref"
                )
        );
        snapshot.addEntry(
                entry(
                        "22222222-2222-4222-8222-222222222222",
                        2,
                        FinancialEntryDirection.CREDIT,
                        "00001-99999999999-17"
                )
        );
        snapshot.finalizeAt(T0.plusSeconds(1));

        assertThrows(
                IllegalArgumentException.class,
                () -> mapper.toRequest(snapshot, context())
        );
    }

    @Test
    void requestLeavesOptionalCommissionAndTaxFieldsUnset()
            throws IllegalAccessException {

        AmplitudePaymentEventRequest request =
                mapper.toRequest(
                        finalizedSnapshot(),
                        context()
                );

        var providerEvent = request.providerEvent();
        var providerClass = providerEvent.getClass();

        assertFalse(providerClass.isRecord());

        for (var field : providerClass.getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(
                    field.getModifiers()
            )) {
                continue;
            }

            String fieldName = field.getName()
                    .toLowerCase(java.util.Locale.ROOT);

            if (fieldName.contains("commission")
                    || fieldName.contains("tax")) {

                field.setAccessible(true);

                org.junit.jupiter.api.Assertions.assertNull(
                        field.get(providerEvent),
                        "Optional field must remain unset: "
                                + field.getName()
                );
            }
        }
    }

    @Test
    void v2UsesCustomerTotalAndPrincipalNotLedgerTotals() {
        var snapshot = v2(true, true);
        var request = mapper.toV2Request(snapshot, context(), "001");
        assertEquals("v2", request.snapshotVersion());
        assertEquals(T0.plusSeconds(2), request.requestedAt());
        assertEquals(snapshot.debtorAccountReference(), request.providerEvent().debtorAccountReference());
        assertEquals(snapshot.creditorAccountReference(), request.providerEvent().creditorAccountReference());
        assertEquals(0, new BigDecimal("1120").compareTo(request.providerEvent().debitAmount()));
        assertEquals(0, new BigDecimal("1000").compareTo(request.providerEvent().creditAmount()));
        assertEquals("00001", request.providerEvent().agsa());
        var provider = request.providerEvent();
        // No native alias duplicates, fees/taxes or bank-owned facts are invented.
        for (Object field : java.util.Arrays.asList(provider.mon1(), provider.mon2(),
                provider.mcom1(), provider.mtax1(), provider.eve(), provider.dco(), provider.dou())) {
            org.junit.jupiter.api.Assertions.assertNull(field);
        }
        assertEquals(6, snapshot.entries().size());
    }

    @Test
    void v2FreeTwoEntrySnapshotCannotEnterLegacyMapper() {
        var snapshot = v2(false, false);
        assertEquals(2, snapshot.entries().size());
        assertThrows(IllegalArgumentException.class, () -> mapper.toRequest(snapshot, context()));
        var event = mapper.toV2Request(snapshot, context(), "001").providerEvent();
        assertEquals(event.debitAmount(), event.creditAmount());
    }

    @Test
    void v2RejectsUnqualifiedMappingAndLegacySnapshot() {
        var snapshot = v2(true, true);
        assertThrows(IllegalArgumentException.class, () -> mapper.toV2Request(snapshot, context(), "002"));
        assertThrows(IllegalArgumentException.class, () -> mapper.toV2Request(finalizedSnapshot(), context(), "001"));
        assertThrows(IllegalArgumentException.class, () -> mapper.toV2Request(snapshot,
                new AmplitudePaymentEventMappingContext("ABC", "VIRPAY", "SIXPAY", T0), "001"));
        assertThrows(IllegalArgumentException.class, () -> mapper.toV2Request(snapshot,
                new AmplitudePaymentEventMappingContext("PAY", "OTHER", "SIXPAY", T0), "001"));
        assertThrows(IllegalArgumentException.class, () -> mapper.toV2Request(snapshot,
                new AmplitudePaymentEventMappingContext("PAY", "VIRPAY", "OTHER", T0), "001"));
    }

    private static PaymentFinancialEventSnapshot v2(boolean cross, boolean fees) {
        var legacy = draftSnapshot();
        String cut = cross ? "00002-99999999999-17" : legacy.creditorAccountReference();
        var snapshot = PaymentFinancialEventSnapshot.draft(legacy.snapshotId(), legacy.paymentId(),
                legacy.publicPaymentReference(), legacy.financialInstitutionCode(),
                legacy.debtorAccountReference(), cut, legacy.requestedAmount(), "v2", T0,
                new BankingEventDetails("PAY", null, "SIXPAY", null, null,
                        "PAIEMENT/" + legacy.publicPaymentReference().value(), null, null, null, "00001"));
        add(snapshot, FinancialEntryDirection.DEBIT, snapshot.debtorAccountReference(), fees ? "1120" : "1000");
        if (cross) {
            add(snapshot, FinancialEntryDirection.CREDIT, "00001-11111111111-01", "1000");
            add(snapshot, FinancialEntryDirection.DEBIT, "00002-11111111111-01", "1000");
        }
        add(snapshot, FinancialEntryDirection.CREDIT, cut, "1000");
        if (fees) {
            add(snapshot, FinancialEntryDirection.CREDIT, "00001-22222222222-01", "100");
            add(snapshot, FinancialEntryDirection.CREDIT, "00001-33333333333-01", "20");
        }
        snapshot.finalizeAt(T0);
        return snapshot;
    }

    private static void add(PaymentFinancialEventSnapshot snapshot, FinancialEntryDirection direction,
                            String account, String amount) {
        int sequence = snapshot.entries().size() + 1;
        snapshot.addEntry(new PaymentFinancialEntrySnapshot(new UUID(0, sequence),
                sequence, direction, account, Money.of(new BigDecimal(amount), "XAF"), T0));
    }

    private static PaymentFinancialEventSnapshot finalizedSnapshot() {
        PaymentFinancialEventSnapshot snapshot =
                draftSnapshot();

        snapshot.addEntry(
                entry(
                        "11111111-1111-4111-8111-111111111111",
                        1,
                        FinancialEntryDirection.DEBIT,
                        "00001-12345678901-42"
                )
        );
        snapshot.addEntry(
                entry(
                        "22222222-2222-4222-8222-222222222222",
                        2,
                        FinancialEntryDirection.CREDIT,
                        "00001-99999999999-17"
                )
        );
        snapshot.finalizeAt(T0.plusSeconds(1));
        return snapshot;
    }

    private static PaymentFinancialEventSnapshot draftSnapshot() {
        return PaymentFinancialEventSnapshot.draft(
                UUID.fromString(
                        "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
                ),
                new PaymentId(
                        UUID.fromString(
                                "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
                        )
                ),
                PublicPaymentReference.of(
                        "PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV"
                ),
                FinancialInstitutionCode.of("LRB"),
                "00001-12345678901-42",
                "00001-99999999999-17",
                money(),
                "v1",
                T0
        );
    }

    private static PaymentFinancialEntrySnapshot entry(
            String id,
            int sequence,
            FinancialEntryDirection direction,
            String accountReference
    ) {
        return new PaymentFinancialEntrySnapshot(
                UUID.fromString(id),
                sequence,
                direction,
                accountReference,
                money(),
                T0
        );
    }

    private static Money money() {
        return Money.of(
                new BigDecimal("1000.00"),
                "XAF"
        );
    }

    private static AmplitudePaymentEventMappingContext context() {
        return new AmplitudePaymentEventMappingContext("PAY", "VIRPAY", "SIXPAY", T0.plusSeconds(2));
    }
}
