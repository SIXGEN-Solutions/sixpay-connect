package com.sixpay.accounting.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** Validates received v2 facts without resolving tariffs or reconstructing Payment entries. */
public final class AccountingFrozenEntries {
    public static final int MAX_ENTRIES = 10;

    private AccountingFrozenEntries() { }

    public interface Entry {
        UUID entrySnapshotId();
        int sequence();
        String direction();
        String accountReference();
        BigDecimal amount();
        Currency currency();
        Instant createdAt();
    }

    public static boolean isV2(String version) {
        return "v2".equals(version);
    }

    /** Preserve historical non-v2 batch/event cardinality. */
    public static void validate(String version, String debtor, String treasury, BigDecimal principal,
                                Currency currency, Instant finalizedAt, List<? extends Entry> entries) {
        if (!isV2(version)) {
            if (entries.size() != 2) {
                throw new IllegalArgumentException("Legacy snapshot must contain exactly two frozen entries");
            }
            return;
        }
        validateV2(debtor, treasury, principal, currency, finalizedAt, entries);
    }

    public static void validateV2(String debtor, String treasury, BigDecimal principal,
                                  Currency currency, Instant finalizedAt, List<? extends Entry> entries) {
        String sourceAgency = agency(debtor);
        agency(treasury);
        if (debtor.equals(treasury) || principal == null || principal.signum() <= 0
                || currency == null || currency.getDefaultFractionDigits() < 0 || finalizedAt == null
                || entries.size() < 2 || entries.size() > MAX_ENTRIES) {
            throw invalid("Invalid frozen header or cardinality");
        }
        var ids = new HashSet<UUID>();
        BigDecimal debits = BigDecimal.ZERO;
        BigDecimal credits = BigDecimal.ZERO;
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            if (entry == null || entry.entrySnapshotId() == null
                    || new UUID(0, 0).equals(entry.entrySnapshotId()) || !ids.add(entry.entrySnapshotId())
                    || entry.sequence() != i + 1 || entry.amount() == null || entry.amount().signum() <= 0
                    || !currency.equals(entry.currency())
                    || entry.amount().stripTrailingZeros().scale() > currency.getDefaultFractionDigits()
                    || entry.createdAt() == null || entry.createdAt().isAfter(finalizedAt)) {
                throw invalid("Invalid entry identity, sequence, amount, currency or timestamp");
            }
            agency(entry.accountReference());
            if ("DEBIT".equals(entry.direction())) {
                debits = debits.add(entry.amount());
            } else if ("CREDIT".equals(entry.direction())) {
                credits = credits.add(entry.amount());
            } else {
                throw invalid("Invalid entry direction");
            }
        }
        var customer = entries.getFirst();
        if (!"DEBIT".equals(customer.direction()) || !debtor.equals(customer.accountReference())) {
            throw invalid("First frozen entry must debit the customer");
        }
        int cursor = 1;
        int allocations = 0;
        BigDecimal allocated = BigDecimal.ZERO;
        while (cursor < entries.size()) {
            var credit = entries.get(cursor++);
            if (!"CREDIT".equals(credit.direction()) || !sourceAgency.equals(agency(credit.accountReference()))
                    || debtor.equals(credit.accountReference())) {
                throw invalid("Invalid source agency credit");
            }
            var destination = credit;
            if (cursor < entries.size() && "DEBIT".equals(entries.get(cursor).direction())) {
                var liaison = entries.get(cursor++);
                if (cursor == entries.size()) throw invalid("Missing destination credit");
                destination = entries.get(cursor++);
                String destinationAgency = agency(liaison.accountReference());
                if (!"CREDIT".equals(destination.direction()) || sourceAgency.equals(destinationAgency)
                        || !destinationAgency.equals(agency(destination.accountReference()))
                        || liaison.accountReference().equals(destination.accountReference())
                        || credit.amount().compareTo(liaison.amount()) != 0
                        || credit.amount().compareTo(destination.amount()) != 0) {
                    throw invalid("Invalid inter-agency liaison allocation");
                }
            }
            if (allocations == 0 && (!treasury.equals(destination.accountReference())
                    || principal.compareTo(destination.amount()) != 0)) {
                throw invalid("Principal credit differs from frozen CUT or amount");
            }
            allocated = allocated.add(destination.amount());
            allocations++;
        }
        // Matching liaison amounts cancel per agency; source debit equals the allocated total.
        if (allocations > 3 || allocated.compareTo(customer.amount()) != 0 || debits.compareTo(credits) != 0) {
            throw invalid("Invalid allocation count, customer total or accounting balance");
        }
    }

    public static boolean sameEntries(List<? extends Entry> left, List<? extends Entry> right) {
        if (left.size() != right.size()) return false;
        for (int i = 0; i < left.size(); i++) {
            var a = left.get(i);
            var b = right.get(i);
            if (!a.entrySnapshotId().equals(b.entrySnapshotId()) || a.sequence() != b.sequence()
                    || !a.direction().equals(b.direction()) || !a.accountReference().equals(b.accountReference())
                    || a.amount().compareTo(b.amount()) != 0 || !a.currency().equals(b.currency())
                    || !sameStoredInstant(a.createdAt(), b.createdAt())) return false;
        }
        return true;
    }

    /** Compare timestamps using PostgreSQL's stored microsecond precision. */
    public static boolean sameStoredInstant(Instant left, Instant right) {
        return left.plusNanos(500).truncatedTo(java.time.temporal.ChronoUnit.MICROS)
                .equals(right.plusNanos(500).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
    }

    private static String agency(String reference) {
        // Physical T1 contract lengths AGE=5, NCP=11, CLC=2.
        if (reference == null || !reference.matches("[0-9]{1,5}-[0-9]{1,11}-[0-9]{1,2}")) {
            throw invalid("Invalid age-ncp-clc account reference");
        }
        return reference.substring(0, reference.indexOf('-'));
    }

    private static IllegalArgumentException invalid(String reason) {
        return new IllegalArgumentException("Invalid v2 frozen accounting entries: " + reason);
    }
}
