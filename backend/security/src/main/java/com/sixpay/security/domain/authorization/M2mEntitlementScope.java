package com.sixpay.security.domain.authorization;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

/** Closed, case-sensitive catalogue; no implicit or wildcard grant. */
public enum M2mEntitlementScope {
    PAYMENT_READ("payment.read"), PAYMENT_INITIATE("payment.initiate"),
    CONFIRMATION_READ("payment.confirmation.read"),
    CONFIRMATION_VERIFY("payment.confirmation.verify"),
    CONFIRMATION_RESEND("payment.confirmation.resend");

    private final String value;
    M2mEntitlementScope(String value) { this.value = value; }
    public String value() { return value; }

    public static boolean contains(String value) {
        for (var scope : values()) if (scope.value.equals(value)) return true;
        return false;
    }

    public static Set<String> validate(Collection<String> requested) {
        if (requested == null || requested.size() > values().length)
            throw new IllegalArgumentException("Invalid M2M scope set");
        var result = new HashSet<String>();
        for (String scope : requested) {
            if (!contains(scope) || !result.add(scope))
                throw new IllegalArgumentException("Unknown or duplicate M2M scope");
        }
        return Set.copyOf(result);
    }

    public static String canonical(Set<String> scopes) {
        return String.join(",", new TreeSet<>(validate(scopes)));
    }
}
