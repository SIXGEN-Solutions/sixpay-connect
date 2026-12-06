package com.sixpay.security.application.port.output;

import com.sixpay.security.domain.authorization.M2mEntitlementOperation;
import com.sixpay.security.domain.authorization.M2mEntitlementPolicy;
import com.sixpay.security.domain.authorization.M2mEntitlementPolicy.ProjectionStatus;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Internal Security persistence boundary. Mutations require the identity lock first. */
public interface M2mEntitlementStore {
    Optional<M2mEntitlementPolicy> lockPolicy(UUID identityId);
    void insertInitialPolicy(UUID identityId, Instant now);
    void replacePolicy(UUID identityId, M2mEntitlementPolicy before, M2mEntitlementPolicy after, Instant now);
    Optional<M2mEntitlementOperation> findOperation(UUID identityId, String correlationId);
    void insertOperation(M2mEntitlementOperation operation);
    void transitionOperation(UUID identityId, String correlationId, long targetVersion,
                             ProjectionStatus status, Instant now);
    Optional<String> findAuthorizedPartner(String clientId, String requiredScope);
}
