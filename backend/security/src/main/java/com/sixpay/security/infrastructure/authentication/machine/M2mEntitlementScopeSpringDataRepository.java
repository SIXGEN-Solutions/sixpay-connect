package com.sixpay.security.infrastructure.authentication.machine;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface M2mEntitlementScopeSpringDataRepository
        extends JpaRepository<M2mEntitlementScopeJpaEntity, M2mEntitlementScopeJpaEntity.Key> {
    List<M2mEntitlementScopeJpaEntity> findAllByMachineIdentityId(UUID identityId);
}
