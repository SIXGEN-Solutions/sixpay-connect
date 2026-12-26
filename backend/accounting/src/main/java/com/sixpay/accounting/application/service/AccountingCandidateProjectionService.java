package com.sixpay.accounting.application.service;

import com.sixpay.accounting.application.port.output.AccountingCandidateProjectionRepository;
import com.sixpay.accounting.domain.model.AccountingCandidateProjection;
import com.sixpay.accounting.domain.model.AccountingFrozenEntries;
import com.sixpay.accounting.events.PaymentT0FinalizedForAccounting;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

public class AccountingCandidateProjectionService {
    private final AccountingCandidateProjectionRepository repository;
    private final Clock clock;

    public AccountingCandidateProjectionService(AccountingCandidateProjectionRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional
    public AccountingCandidateProjection project(PaymentT0FinalizedForAccounting event) {
        Objects.requireNonNull(event, "event");
        var byEvent = repository.findByEventId(event.eventId());
        if (byEvent.isPresent()) return requireConsistentReplay(byEvent.get(), event);
        var byBusiness = repository.findByBusinessIdentity(event.paymentId(), event.financialSnapshotId());
        if (byBusiness.isPresent()) return requireConsistentReplay(byBusiness.get(), event);
        return repository.save(AccountingCandidateProjection.from(event, Instant.now(clock)));
    }

    private static AccountingCandidateProjection requireConsistentReplay(
            AccountingCandidateProjection existing, PaymentT0FinalizedForAccounting event) {
        if (AccountingFrozenEntries.isV2(existing.financialSnapshotVersion())
                || AccountingFrozenEntries.isV2(event.financialSnapshotVersion())) {
            if (!existing.paymentId().equals(event.paymentId())
                    || !existing.financialSnapshotId().equals(event.financialSnapshotId())
                    || !existing.financialSnapshotVersion().equals(event.financialSnapshotVersion())
                    || !existing.publicPaymentReference().equals(event.publicPaymentReference())
                    || !existing.partnerId().equals(event.partnerId())
                    || !existing.financialInstitutionCode().equals(event.financialInstitutionCode())
                    || !existing.bankReference().equals(event.bankReference())
                    || !existing.accountingBusinessDate().equals(event.accountingBusinessDate())
                    || !AccountingFrozenEntries.sameStoredInstant(existing.t0ObservedAt(), event.t0ObservedAt())
                    || !AccountingFrozenEntries.sameStoredInstant(existing.financialSnapshotFinalizedAt(),
                            event.financialSnapshotFinalizedAt())
                    || !AccountingFrozenEntries.sameStoredInstant(existing.paymentOccurredAt(), event.paymentOccurredAt())
                    || !existing.debtorAccountReference().equals(event.debtorAccountReference())
                    || !existing.creditorAccountReference().equals(event.creditorAccountReference())
                    || existing.amount().compareTo(event.amount()) != 0
                    || !existing.currency().equals(event.currency())
                    || !AccountingFrozenEntries.sameEntries(existing.entries(), event.entries())) {
                throw new IllegalStateException("Conflicting replay of frozen v2 accounting snapshot");
            }
        }
        return existing;
    }
}
