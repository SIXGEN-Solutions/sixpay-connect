package com.sixpay.administration.infrastructure.persistence;

import java.time.Instant;
import com.sixpay.administration.application.port.output.GeneralParameterManagementPort;
import com.sixpay.administration.domain.model.GeneralParameter;
import com.sixpay.administration.application.model.GeneralParameterPage;
import com.sixpay.administration.domain.model.GeneralParameterChange;
import org.springframework.stereotype.Repository;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

@Repository
public class GeneralParameterManagementAdapter implements GeneralParameterManagementPort {
    private final GeneralParameterSpringDataRepository repository;
    private final GeneralParameterHistorySpringDataRepository history;

    public GeneralParameterManagementAdapter(GeneralParameterSpringDataRepository repository,
                                             GeneralParameterHistorySpringDataRepository history) {
        this.repository = repository;
        this.history = history;
    }

    @Override
    public GeneralParameterPage<GeneralParameter> search(String query, int page, int size) {
        return pageResult(repository.search(query, PageRequest.of(page, size)).map(GeneralParameterJpaEntity::toDomain));
    }

    @Override
    public Optional<GeneralParameter> find(String code) {
        return repository.findById(code).map(GeneralParameterJpaEntity::toDomain);
    }

    @Override
    public Optional<GeneralParameter> findForUpdate(String code) {
        return repository.findLockedByTypeCode(code).map(GeneralParameterJpaEntity::toDomain);
    }

    @Override
    public void insert(GeneralParameter value) {
        repository.saveAndFlush(new GeneralParameterJpaEntity(value));
    }

    @Override
    public void replace(GeneralParameter value) {
        GeneralParameterJpaEntity entity = repository.findLockedByTypeCode(value.typeCode())
                .orElseThrow(() -> new IllegalStateException("Parameter was concurrently removed"));
        entity.replace(value);
        repository.saveAndFlush(entity);
    }

    @Override
    public void appendHistory(GeneralParameterChange change) {
        history.saveAndFlush(new GeneralParameterHistoryJpaEntity(change));
    }

    @Override
    public Optional<GeneralParameterChange> findHistory(java.util.UUID historyId) {
        return history.findById(historyId).map(GeneralParameterHistoryJpaEntity::toDomain);
    }

    @Override
    public GeneralParameterPage<GeneralParameterChange> history(String code, int page, int size) {
        return pageResult(history.history(code, PageRequest.of(page, size)).map(GeneralParameterHistoryJpaEntity::toDomain));
    }

    @Override
    public GeneralParameterPage<GeneralParameterChange> globalHistory(String code, String actor, String operation, Instant from, Instant to, int page, int size) {
        return pageResult(history.globalHistory(code, actor, operation, from, to, PageRequest.of(page, size)).map(GeneralParameterHistoryJpaEntity::toDomain));
    }
    private static <T> GeneralParameterPage<T> pageResult(Page<T> result) {
        return new GeneralParameterPage<>(result.getContent(), result.getTotalElements(),
                result.getTotalPages(), result.getNumber(), result.getSize());
    }

}
