package com.sixpay.payment.domain.model.financial;

import com.sixpay.sharedkernel.domain.valueobject.Money;

import java.time.Instant;
import java.util.List;

/** Invariants for the internal v2 layout only. Legacy snapshots are unchanged. */
final class FinancialSnapshotV2Rules {
    private FinancialSnapshotV2Rules() { }

    static void validate(String debtorReference, String treasuryReference, Money principal,
                         List<PaymentFinancialEntrySnapshot> entries, Instant finalizedAt) {
        var debtor = FinancialAccountReference.parse(debtorReference);
        var treasury = FinancialAccountReference.parse(treasuryReference);
        if (entries.size() < 2) {
            throw invalid("Missing customer debit or allocation");
        }

        Money debits = Money.zero(principal.currency());
        Money credits = Money.zero(principal.currency());
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            if (entry.sequence() != i + 1 || entry.createdAt().isAfter(finalizedAt)
                    || !entry.amount().currency().equals(principal.currency())
                    || principal.currency().getDefaultFractionDigits() < 0
                    || entry.amount().amount().scale() > principal.currency().getDefaultFractionDigits()) {
                throw invalid("Invalid sequence, time, currency or monetary precision");
            }
            FinancialAccountReference.parse(entry.accountReference());
            if (entry.direction() == FinancialEntryDirection.DEBIT) {
                debits = debits.add(entry.amount());
            } else {
                credits = credits.add(entry.amount());
            }
        }

        var customerDebit = entries.getFirst();
        if (customerDebit.direction() != FinancialEntryDirection.DEBIT
                || !debtorReference.equals(customerDebit.accountReference())) {
            throw invalid("First entry must debit the customer");
        }

        int cursor = 1;
        int allocations = 0;
        Money allocated = Money.zero(principal.currency());
        while (cursor < entries.size()) {
            var credit = entries.get(cursor++);
            if (credit.direction() != FinancialEntryDirection.CREDIT) {
                throw invalid("Expected allocation credit");
            }
            var creditAccount = FinancialAccountReference.parse(credit.accountReference());
            if (!debtor.branch().equals(creditAccount.branch()) || debtor.equals(creditAccount)) {
                throw invalid("Invalid source credit account");
            }
            var destination = credit;
            // A cross-branch allocation is exactly source credit, destination liaison debit, destination credit.
            if (cursor < entries.size()
                    && entries.get(cursor).direction() == FinancialEntryDirection.DEBIT) {
                var liaisonDebit = entries.get(cursor++);
                if (cursor == entries.size()) {
                    throw invalid("Missing credit after destination liaison debit");
                }
                destination = entries.get(cursor++);
                var debitAccount = FinancialAccountReference.parse(liaisonDebit.accountReference());
                var destinationAccount = FinancialAccountReference.parse(destination.accountReference());
                if (destination.direction() != FinancialEntryDirection.CREDIT
                        || debtor.branch().equals(debitAccount.branch())
                        || !debitAccount.branch().equals(destinationAccount.branch())
                        || debitAccount.equals(destinationAccount)
                        || !credit.amount().equals(liaisonDebit.amount())
                        || !credit.amount().equals(destination.amount())) {
                    throw invalid("Invalid inter-branch allocation");
                }
            }
            if (allocations == 0 && (!treasury.canonical().equals(destination.accountReference())
                    || !principal.equals(destination.amount()))) {
                throw invalid("Principal allocation differs from frozen Treasury or requested amount");
            }
            allocated = allocated.add(destination.amount());
            allocations++;
        }

        // MVP admits principal, optional commission, optional tax on commission.
        if (allocations > 3 || !allocated.equals(customerDebit.amount()) || !debits.equals(credits)) {
            throw invalid("Invalid allocation count, customer total or ledger balance");
        }
    }

    private static IllegalArgumentException invalid(String reason) {
        return new IllegalArgumentException("Invalid v2 financial snapshot: " + reason);
    }
}
