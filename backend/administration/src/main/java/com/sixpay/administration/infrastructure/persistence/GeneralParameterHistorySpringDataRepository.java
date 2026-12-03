package com.sixpay.administration.infrastructure.persistence;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.UUID;
import java.time.Instant;

public interface GeneralParameterHistorySpringDataRepository extends JpaRepository<GeneralParameterHistoryJpaEntity, UUID> {
    @Query("select h from GeneralParameterHistoryJpaEntity h where h.typeCode = :code order by h.changedAt desc, h.id desc")
    Page<GeneralParameterHistoryJpaEntity> history(@Param("code") String code, Pageable pageable);

    @Query("select h from GeneralParameterHistoryJpaEntity h where "
            + "(:code = '' or lower(h.typeCode) like lower(concat('%', :code, '%'))) "
            + "and (:actor = '' or lower(h.actor) like lower(concat('%', :actor, '%'))) "
            + "and (:operation = '' or h.operation = :operation) "
            + "and (:from is null or h.changedAt >= :from) "
            + "and (:to is null or h.changedAt <= :to) "
            + "order by h.changedAt desc, h.id desc")
    Page<GeneralParameterHistoryJpaEntity> globalHistory(@Param("code") String code,
            @Param("actor") String actor, @Param("operation") String operation,
            @Param("from") Instant from, @Param("to") Instant to, Pageable pageable);
}
