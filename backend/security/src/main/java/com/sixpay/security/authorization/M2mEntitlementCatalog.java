package com.sixpay.security.authorization;

import com.sixpay.security.domain.authorization.M2mEntitlementScope;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/** Public read-only surface of the closed M2M entitlement catalogue. */
public final class M2mEntitlementCatalog {
    private M2mEntitlementCatalog() { }

    public static boolean contains(String scope) {
        return M2mEntitlementScope.contains(scope);
    }

    public static Set<String> validate(Collection<String> scopes) {
        return M2mEntitlementScope.validate(scopes);
    }

    public static List<String> values() {
        return Arrays.stream(M2mEntitlementScope.values())
                .map(M2mEntitlementScope::value).toList();
    }
}
