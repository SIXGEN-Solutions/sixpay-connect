package com.sixpay.security.infrastructure.authentication.machine;

import com.sixpay.security.domain.authorization.M2mEntitlementPolicy.ProjectionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.UUID;

public interface M2mEntitlementOperationSpringDataRepository
        extends JpaRepository<M2mEntitlementOperationJpaEntity, M2mEntitlementOperationJpaEntity.Key> {
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update M2mEntitlementOperationJpaEntity o set o.projectionStatus = :newStatus, o.updatedAt = :now
        where o.machineIdentityId = :id and o.correlationId = :correlation
          and o.targetVersion = :version and o.projectionStatus = :oldStatus
        """)
    int transition(@Param("id") UUID id, @Param("correlation") String correlation,
            @Param("version") long version, @Param("oldStatus") ProjectionStatus oldStatus,
            @Param("newStatus") ProjectionStatus newStatus, @Param("now") Instant now);
}
