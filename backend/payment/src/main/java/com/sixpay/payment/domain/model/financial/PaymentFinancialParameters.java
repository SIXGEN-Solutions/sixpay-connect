package com.sixpay.payment.domain.model.financial;

import com.sixpay.payment.domain.model.FinancialInstitutionCode;
import com.sixpay.sharedkernel.domain.valueobject.Money;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Immutable resolution result; not a persisted or authorized financial snapshot. */
public record PaymentFinancialParameters(
        FinancialInstitutionCode institution,
        String operationCode,
        FinancialAccountReference debtor,
        Money principal,
        CommissionMode commissionMode,
        BigDecimal commissionValue,
        BigDecimal taxRate,
        List<Allocation> allocations
) {
    public enum CommissionMode { NONE, FIXED, PERCENT }
    public enum Flow { PRINCIPAL, COMMISSION, TAX }

    public PaymentFinancialParameters {
        Objects.requireNonNull(institution);
        Objects.requireNonNull(operationCode);
        Objects.requireNonNull(debtor);
        Objects.requireNonNull(principal);
        Objects.requireNonNull(commissionMode);
        Objects.requireNonNull(commissionValue);
        Objects.requireNonNull(taxRate);
        allocations = List.copyOf(allocations);
        if (allocations.isEmpty() || allocations.getFirst().flow() != Flow.PRINCIPAL
                || !allocations.getFirst().amount().equals(principal)
                || allocations.stream().map(Allocation::flow).distinct().count() != allocations.size()) {
            throw new IllegalArgumentException("Invalid financial allocation set");
        }
        for (Allocation allocation : allocations) {
            if (!allocation.amount().currency().equals(principal.currency())
                    || debtor.equals(allocation.destination())) {
                throw new IllegalArgumentException("Invalid financial allocation");
            }
            boolean interBranch = !debtor.branch().equals(allocation.destination().branch());
            if (interBranch != allocation.liaison().isPresent()) {
                throw new IllegalArgumentException("Invalid liaison requirement");
            }
            allocation.liaison().ifPresent(pair -> {
                if (!debtor.branch().equals(pair.sourceCredit().branch())
                        || !allocation.destination().branch().equals(pair.destinationDebit().branch())
                        || pair.sourceCredit().equals(debtor)
                        || pair.destinationDebit().equals(allocation.destination())) {
                    throw new IllegalArgumentException("Invalid liaison routing");
                }
            });
        }
    }

    public Money commission() {
        return amount(Flow.COMMISSION);
    }

    public Money tax() {
        return amount(Flow.TAX);
    }

    public Money total() {
        return principal.add(commission()).add(tax());
    }

    private Money amount(Flow flow) {
        return allocations.stream().filter(a -> a.flow() == flow)
                .map(Allocation::amount).findFirst().orElseGet(() -> Money.zero(principal.currency()));
    }

    public record Allocation(Flow flow, Money amount, FinancialAccountReference destination,
                             Optional<LiaisonPair> liaison) {
        public Allocation {
            Objects.requireNonNull(flow);
            Objects.requireNonNull(amount);
            Objects.requireNonNull(destination);
            Objects.requireNonNull(liaison);
            if (!amount.isPositive()) {
                throw new IllegalArgumentException("Allocation amount must be positive");
            }
        }
    }

    public record LiaisonPair(FinancialAccountReference sourceCredit,
                              FinancialAccountReference destinationDebit) {
        public LiaisonPair {
            Objects.requireNonNull(sourceCredit);
            Objects.requireNonNull(destinationDebit);
        }
    }

    @Override
    public String toString() {
        return "PaymentFinancialParameters[protected]";
    }
}
