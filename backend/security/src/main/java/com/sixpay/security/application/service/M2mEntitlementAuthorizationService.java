package com.sixpay.security.application.service;

import com.sixpay.security.application.port.input.M2mEntitlementAuthorizationUseCase;
import com.sixpay.security.application.port.output.M2mEntitlementStore;
import com.sixpay.security.application.port.output.PartnerEligibilityPort;
import com.sixpay.security.domain.authorization.M2mEntitlementScope;
import java.util.Objects;

/** No cache, no JWT-only fallback. All unavailable or indeterminate reads deny. */
public final class M2mEntitlementAuthorizationService implements M2mEntitlementAuthorizationUseCase {
    private final M2mEntitlementStore store;
    private final PartnerEligibilityPort eligibility;

    public M2mEntitlementAuthorizationService(M2mEntitlementStore store, PartnerEligibilityPort eligibility) {
        this.store = Objects.requireNonNull(store);
        this.eligibility = Objects.requireNonNull(eligibility);
    }

    @Override public boolean isAuthorized(String clientId, String requiredScope) {
        if (clientId == null || clientId.isBlank() || !M2mEntitlementScope.contains(requiredScope)) return false;
        try {
            return store.findAuthorizedPartner(clientId, requiredScope)
                    .filter(eligibility::isActivePartner).isPresent();
        } catch (RuntimeException unavailable) {
            // Fail closed without disclosing SQL/provider/request data.
            return false;
        }
    }
}
