package com.sixpay.security.infrastructure.authentication.machine;

import com.sixpay.security.domain.authorization.M2mEntitlementPolicy.ProjectionStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface M2mEntitlementPolicySpringDataRepository extends JpaRepository<M2mEntitlementPolicyJpaEntity, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from M2mEntitlementPolicyJpaEntity p where p.machineIdentityId = :id")
    Optional<M2mEntitlementPolicyJpaEntity> findLocked(@Param("id") UUID id);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        update M2mEntitlementPolicyJpaEntity p set p.policyVersion = :newVersion,
            p.projectionStatus = :newStatus, p.updatedAt = :now
        where p.machineIdentityId = :id and p.policyVersion = :oldVersion and p.projectionStatus = :oldStatus
        """)
    int compareAndSet(@Param("id") UUID id, @Param("oldVersion") long oldVersion,
            @Param("oldStatus") ProjectionStatus oldStatus, @Param("newVersion") long newVersion,
            @Param("newStatus") ProjectionStatus newStatus, @Param("now") Instant now);
}
