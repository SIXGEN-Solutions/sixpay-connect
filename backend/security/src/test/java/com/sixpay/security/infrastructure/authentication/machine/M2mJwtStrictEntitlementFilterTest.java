package com.sixpay.security.infrastructure.authentication.machine;

import com.sixpay.security.application.port.input.M2mEntitlementAuthorizationUseCase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class M2mJwtStrictEntitlementFilterTest {
    private final JwtDecoder decoder = mock(JwtDecoder.class);
    private final M2mEntitlementAuthorizationUseCase guard = mock(M2mEntitlementAuthorizationUseCase.class);
    private final M2mJwtAuthenticationFilter filter = new M2mJwtAuthenticationFilter(decoder, guard);

    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    private void token(String scope) {
        when(decoder.decode("same-token")).thenReturn(Jwt.withTokenValue("same-token")
                .header("alg", "RS256").subject("service-account-uuid")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300))
                .claim("azp", "machine-1").claim("scope", scope).audience(List.of("sixpay-api")).build());
    }
    private int request(boolean shouldReach) throws Exception {
        var req = new MockHttpServletRequest("GET", "/api/v1/payments/PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV");
        req.addHeader("Authorization", "Bearer same-token");
        var res = new MockHttpServletResponse();
        var reached = new AtomicBoolean();
        filter.doFilter(req, res, (r, s) -> reached.set(true));
        assertEquals(shouldReach, reached.get());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        return res.getStatus();
    }
    @Test void sameTokenDeniedImmediatelyAfterAuthorityRemoved() throws Exception {
        token("payment.read");
        when(guard.isAuthorized("machine-1", "payment.read")).thenReturn(true, false);
        assertEquals(200, request(true));
        assertEquals(403, request(false));
        verify(guard, times(2)).isAuthorized("machine-1", "payment.read");
    }
    @Test void guardFailureNeverFallsBackToJwt() throws Exception {
        token("payment.read");
        when(guard.isAuthorized("machine-1", "payment.read")).thenThrow(new IllegalStateException("unavailable"));
        assertEquals(403, request(false));
    }
    @Test void jwtScopeStillRequired() throws Exception {
        token("payment.initiate");
        assertEquals(403, request(false));
        verifyNoInteractions(guard);
    }
}
