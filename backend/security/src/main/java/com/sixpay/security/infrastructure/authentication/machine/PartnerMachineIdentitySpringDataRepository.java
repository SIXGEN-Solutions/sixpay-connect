package com.sixpay.security.infrastructure.authentication.machine;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.Optional;
import java.util.UUID;

public interface PartnerMachineIdentitySpringDataRepository
        extends JpaRepository<PartnerMachineIdentityJpaEntity, UUID> {

    Optional<PartnerMachineIdentityJpaEntity> findByMachineSubject(String machineSubject);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from PartnerMachineIdentityJpaEntity m where m.machineSubject = :subject")
    Optional<PartnerMachineIdentityJpaEntity> findLockedByMachineSubject(@Param("subject") String subject);

    Optional<PartnerMachineIdentityJpaEntity> findByMachineSubjectAndEnabledTrue(
            String machineSubject
    );
}
