package com.sixpay.security.authentication;

import com.sixpay.security.application.port.input.RevocationReconciliationHttpBoundary;
import com.sixpay.security.domain.authentication.AuthenticationMethod;
import com.sixpay.security.infrastructure.authentication.session.SpringSecuritySessionManager;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RevocationReconciliationMarkerTest {
    private final RevocationReconciliationHttpBoundary boundary = RevocationReconciliationSessionFilter.boundary();
    private final CookieCsrfTokenRepository csrf = CookieCsrfTokenRepository.withHttpOnlyFalse();
    private final SpringSecuritySessionManager sessions = new SpringSecuritySessionManager(
            new HttpSessionSecurityContextRepository(), csrf);
    private final MockEnvironment environment = new MockEnvironment()
            .withProperty("sixpay.administration.keycloak.enabled", "true")
            .withProperty("sixpay.administration.m2m-recovery.maintenance-enabled", "true");
    private final RevocationReconciliationSessionFilter filter =
            new RevocationReconciliationSessionFilter(sessions, csrf, environment);

    @AfterEach void clearContext() { SecurityContextHolder.clearContext(); }

    private MockHttpServletRequest request() {
        return new MockHttpServletRequest("POST", RevocationReconciliationHttpBoundary.PATH);
    }

    private MockHttpServletRequest authenticatedRequest() {
        var request = request();
        var response = new MockHttpServletResponse();
        sessions.startSession(new AuthenticatedUser("admin", "admin", Set.of("ROLE_ADMIN")),
                AuthenticationMethod.OIDC, request, response);
        var cookie = response.getCookie("XSRF-TOKEN");
        assertNotNull(cookie);
        request.setCookies(cookie);
        request.addHeader("X-XSRF-TOKEN", cookie.getValue());
        return request;
    }

    @Test void publicContractExposesNoMutation() throws Exception {
        assertTrue(Arrays.stream(RevocationReconciliationHttpBoundary.class.getMethods())
                .noneMatch(m -> Set.of("mark", "clear").contains(m.getName())));
        assertFalse(Modifier.isPublic(RevocationReconciliationMarker.class.getModifiers()));
        for (String name : Set.of("mark", "clear")) {
            int visibility = RevocationReconciliationMarker.class.getDeclaredMethod(name,
                    jakarta.servlet.http.HttpServletRequest.class).getModifiers();
            assertEquals(0, visibility & (Modifier.PUBLIC | Modifier.PROTECTED | Modifier.PRIVATE));
        }
    }

    @Test void arbitraryRequestAttributesCannotForgeMarker() {
        var request = request();
        request.setAttribute(RevocationReconciliationMarker.class.getName(), Boolean.TRUE);
        request.setAttribute(RevocationReconciliationHttpBoundary.class.getName(), Boolean.TRUE);
        assertFalse(boundary.isVerified(request));
    }

    @Test void markerExistsOnlyDuringApprovedFilterInvocation() throws Exception {
        var request = authenticatedRequest();
        assertFalse(boundary.isVerified(request));
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            assertTrue(boundary.isVerified(request));
            assertFalse(boundary.isVerified(request()));
        });
        assertFalse(boundary.isVerified(request));
    }

    @Test void markerIsClearedWhenDownstreamThrows() {
        var request = authenticatedRequest();
        assertThrows(ServletException.class, () -> filter.doFilter(request,
                new MockHttpServletResponse(), (req, res) -> {
                    assertTrue(boundary.isVerified(request));
                    throw new ServletException("synthetic downstream failure");
                }));
        assertFalse(boundary.isVerified(request));
    }

    @Test void rejectedRequestClearsPreexistingMarker() throws Exception {
        var request = authenticatedRequest();
        RevocationReconciliationMarker.mark(request);
        request.addHeader("Authorization", "Bearer synthetic");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> fail("Rejected request reached chain"));
        assertEquals(403, response.getStatus());
        assertFalse(boundary.isVerified(request));
    }

    @Test void readWithoutMaintenanceOrCsrfUsesHumanSession() throws Exception {
        environment.setProperty("sixpay.administration.m2m-recovery.maintenance-enabled", "false");
        var request = authenticatedRequest();
        request.setMethod("GET");
        request.removeHeader("X-XSRF-TOKEN");
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            assertTrue(boundary.isVerified(request));
            request.setMethod("POST");
            assertFalse(boundary.isVerified(request));
            request.setMethod("GET");
        });
        assertFalse(boundary.isVerified(request));
    }
    @Test void markerCannotAuthorizeAnotherMethodOrRoute() {
        var request = new MockHttpServletRequest("PUT", RevocationReconciliationHttpBoundary.PATH);
        RevocationReconciliationMarker.mark(request);
        assertFalse(boundary.isVerified(request));
        var other = new MockHttpServletRequest("POST", "/unrelated");
        RevocationReconciliationMarker.mark(other);
        assertFalse(boundary.isVerified(other));
    }
}
