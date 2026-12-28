package com.sixpay.accounting.infrastructure.tfj.persistence;

import com.sixpay.accounting.application.port.output.TfjConfirmationRepository;
import com.sixpay.accounting.domain.model.TfjConfirmation;
import com.sixpay.accounting.domain.model.TfjStatus;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Repository
public class AccountingTfjConfirmationRepositoryAdapter
        implements TfjConfirmationRepository {

    private static final Sort OPERATIONAL_SORT = Sort.by(
            Sort.Order.desc("receivedAt"),
            Sort.Order.asc("confirmationId")
    );

    private final AccountingTfjConfirmationSpringDataRepository repository;

    public AccountingTfjConfirmationRepositoryAdapter(
            AccountingTfjConfirmationSpringDataRepository repository
    ) {
        this.repository = Objects.requireNonNull(repository);
    }

    @Override
    public Optional<TfjConfirmation> findByConfirmationId(
            UUID confirmationId
    ) {
        return repository.findById(confirmationId)
                .map(
                        AccountingTfjConfirmationJpaEntity::toDomain
                );
    }

    @Override
    public Optional<TfjConfirmation> findByIdempotencyKey(
            String idempotencyKey
    ) {
        return repository.findByIdempotencyKey(
                        idempotencyKey
                )
                .map(
                        AccountingTfjConfirmationJpaEntity::toDomain
                );
    }

    @Override
    public TfjConfirmationRepository.OperationalPage searchOperational(
            LocalDate businessDate,
            String paymentReference,
            String bankPostingReference,
            int page,
            int size
    ) {
        var result = repository.findAll(
                operationalFilters(businessDate, paymentReference, bankPostingReference),
                PageRequest.of(page, size, OPERATIONAL_SORT)
        );

        return new TfjConfirmationRepository.OperationalPage(
                result.getContent().stream()
                        .map(AccountingTfjConfirmationJpaEntity::toDomain)
                        .toList(),
                result.getTotalElements()
        );
    }

    @Override
    public List<TfjConfirmation> searchOperationalAll(
            LocalDate businessDate,
            String paymentReference,
            String bankPostingReference
    ) {
        return repository.findAll(
                        operationalFilters(businessDate, paymentReference, bankPostingReference),
                        OPERATIONAL_SORT
                )
                .stream()
                .map(AccountingTfjConfirmationJpaEntity::toDomain)
                .toList();
    }

    private static Specification<AccountingTfjConfirmationJpaEntity> operationalFilters(
            LocalDate businessDate,
            String paymentReference,
            String bankPostingReference
    ) {
        return (root, query, builder) -> {
            List<Predicate> predicates = new ArrayList<>();
            // Omit absent filters instead of binding untyped nullable SQL parameters.
            if (businessDate != null) {
                predicates.add(builder.equal(root.<LocalDate>get("businessDate"), businessDate));
            }
            if (paymentReference != null) {
                predicates.add(builder.like(
                        builder.lower(root.<String>get("paymentReference")),
                        builder.lower(builder.literal("%" + paymentReference + "%"))
                ));
            }
            if (bankPostingReference != null) {
                predicates.add(builder.like(
                        builder.lower(root.<String>get("bankPostingReference")),
                        builder.lower(builder.literal("%" + bankPostingReference + "%"))
                ));
            }
            return builder.and(predicates.toArray(Predicate[]::new));
        };
    }

    @Override
    public TfjConfirmation save(
            TfjConfirmation confirmation
    ) {
        var existing = repository.findById(
                confirmation.confirmationId()
        );

        AccountingTfjConfirmationJpaEntity entity;
        if (existing.isPresent()) {
            entity = existing.orElseThrow();
            entity.synchronizeMutableState(confirmation);
        } else {
            entity =
                    AccountingTfjConfirmationJpaEntity
                            .fromDomain(confirmation);
        }

        return repository.save(entity).toDomain();
    }

    public long countPendingFinalityPublication() {
        return repository
                .countByMatchedPaymentIdIsNotNullAndFinalityPublishedAtIsNullAndStatusIn(
                        List.of(TfjStatus.INTEGRATED, TfjStatus.FAILED)
                );
    }

    @Override
    public List<TfjConfirmation>
    findPendingFinalityPublication(int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException(
                    "limit must be positive"
            );
        }

        return repository
                .findByMatchedPaymentIdIsNotNullAndFinalityPublishedAtIsNullOrderByReceivedAtAsc(
                        PageRequest.of(0, limit)
                )
                .stream()
                .map(
                        AccountingTfjConfirmationJpaEntity::toDomain
                )
                .filter(TfjConfirmation::terminal)
                .toList();
    }
}
