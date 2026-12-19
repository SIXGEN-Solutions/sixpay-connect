package com.sixpay.security.application.service;

import com.sixpay.security.application.port.output.M2mEntitlementStore;
import com.sixpay.security.application.port.output.PartnerEligibilityPort;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class M2mEntitlementAuthorizationServiceTest {
    private final M2mEntitlementStore store = mock(M2mEntitlementStore.class);
    private final PartnerEligibilityPort eligibility = mock(PartnerEligibilityPort.class);
    private final M2mEntitlementAuthorizationService service = new M2mEntitlementAuthorizationService(store, eligibility);
    @Test void noFallbackAndNoCache() {
        when(store.findAuthorizedPartner("machine", "payment.read")).thenReturn(Optional.of("P1"), Optional.empty());
        when(eligibility.isActivePartner("P1")).thenReturn(true);
        assertTrue(service.isAuthorized("machine", "payment.read"));
        assertFalse(service.isAuthorized("machine", "payment.read"));
        verify(store, times(2)).findAuthorizedPartner("machine", "payment.read");
    }
    @Test void inactivePartnerAndUnavailableReadsDeny() {
        when(store.findAuthorizedPartner("machine", "payment.read")).thenReturn(Optional.of("P1"));
        assertFalse(service.isAuthorized("machine", "payment.read"));
        when(eligibility.isActivePartner("P1")).thenThrow(new IllegalStateException("unavailable"));
        assertFalse(service.isAuthorized("machine", "payment.read"));
        when(store.findAuthorizedPartner("machine", "payment.read")).thenThrow(new IllegalStateException("unavailable"));
        assertFalse(service.isAuthorized("machine", "payment.read"));
    }
    @Test void invalidInputsNeverAccessPersistence() {
        assertFalse(service.isAuthorized("machine", "payment.*"));
        assertFalse(service.isAuthorized(null, "payment.read"));
        verifyNoInteractions(store, eligibility);
    }
}
