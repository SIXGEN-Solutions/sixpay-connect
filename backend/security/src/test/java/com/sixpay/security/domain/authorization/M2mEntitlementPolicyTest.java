package com.sixpay.security.domain.authorization;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static com.sixpay.security.domain.authorization.M2mEntitlementPolicy.ProjectionStatus.*;

class M2mEntitlementPolicyTest {
    @Test void closedCatalogueRejectsUnknownDuplicatesAndCaseChanges() {
        assertEquals(5, M2mEntitlementScope.values().length);
        assertThrows(IllegalArgumentException.class, () -> M2mEntitlementScope.validate(List.of("payment.*")));
        assertThrows(IllegalArgumentException.class, () -> M2mEntitlementScope.validate(List.of("PAYMENT.READ")));
        assertThrows(IllegalArgumentException.class, () -> M2mEntitlementScope.validate(List.of("payment.read", "payment.read")));
    }
    @Test void initialAndPendingNeverAuthorize() {
        var initial = M2mEntitlementPolicy.initial();
        assertFalse(initial.allows("payment.read"));
        var pending = initial.reserve(Set.of("payment.read"));
        assertEquals(1L, pending.version());
        assertEquals(PENDING, pending.projectionStatus());
        assertTrue(pending.effectiveScopes().isEmpty());
        assertFalse(pending.allows("payment.read"));
        assertThrows(IllegalStateException.class, () -> pending.confirm(Set.of("payment.initiate")));
        assertTrue(pending.confirm(Set.of("payment.read")).allows("payment.read"));
    }
    @Test void withdrawalAndUncertaintyAreFailClosed() {
        var confirmed = M2mEntitlementPolicy.initial().reserve(Set.of("payment.read", "payment.initiate"))
                .confirm(Set.of("payment.read", "payment.initiate"));
        var pending = confirmed.reserve(Set.of("payment.initiate", "payment.confirmation.read"));
        assertEquals(Set.of("payment.initiate"), pending.effectiveScopes());
        assertFalse(pending.allows("payment.initiate"));
        assertFalse(pending.uncertain(UNKNOWN).allows("payment.initiate"));
        assertFalse(pending.uncertain(DRIFT).allows("payment.initiate"));
        assertThrows(IllegalStateException.class, () -> pending.uncertain(UNKNOWN).reserve(Set.of()));
        var done = pending.confirm(pending.desiredScopes());
        assertFalse(done.allows("payment.read"));
        assertTrue(done.allows("payment.initiate"));
    }
    @Test void canonicalRequestIgnoresScopeOrderButNotReasonOrVersion() {
        var a = M2mEntitlementOperation.canonical("P1", 0, "test", Set.of("payment.read", "payment.initiate"));
        var b = M2mEntitlementOperation.canonical("P1", 0, "test", Set.of("payment.initiate", "payment.read"));
        assertEquals(a, b);
        assertNotEquals(a, M2mEntitlementOperation.canonical("P1", 1, "test", Set.of("payment.read", "payment.initiate")));
        assertNotEquals(a, M2mEntitlementOperation.canonical("P1", 0, "other", Set.of("payment.read", "payment.initiate")));
    }
}
