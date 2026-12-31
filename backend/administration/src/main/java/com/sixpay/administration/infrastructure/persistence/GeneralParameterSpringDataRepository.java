package com.sixpay.administration.infrastructure.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.Optional;

public interface GeneralParameterSpringDataRepository
        extends JpaRepository<GeneralParameterJpaEntity, String> {
    @Query("select p from GeneralParameterJpaEntity p where :query = '' or "
            + "lower(p.typeCode) like lower(concat('%', :query, '%')) or "
            + "lower(p.description) like lower(concat('%', :query, '%')) order by p.typeCode")
    Page<GeneralParameterJpaEntity> search(@Param("query") String query, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from GeneralParameterJpaEntity p where p.typeCode = :code")
    Optional<GeneralParameterJpaEntity> findLockedByTypeCode(@Param("code") String code);
}
