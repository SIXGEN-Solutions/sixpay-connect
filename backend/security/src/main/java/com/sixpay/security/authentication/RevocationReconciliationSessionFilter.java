package com.sixpay.security.authentication;

import com.sixpay.security.application.port.input.RevocationReconciliationHttpBoundary;
import com.sixpay.security.infrastructure.authentication.session.SpringSecuritySessionManager;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Installed only in the approved default chain, before CsrfFilter and bearer authentication.
 * Explicit cookie/header validation is additional to (not a replacement for) CsrfFilter.
 * Not a servlet filter bean: no independent registration or second security chain.
 */
public final class RevocationReconciliationSessionFilter extends OncePerRequestFilter {
    private final SpringSecuritySessionManager sessions;
    private final CsrfTokenRepository csrf;
    private final Environment environment;
    public RevocationReconciliationSessionFilter(SpringSecuritySessionManager sessions,
            CsrfTokenRepository csrf, Environment environment) {
        this.sessions = sessions; this.csrf = csrf; this.environment = environment;
    }
    /** Public factory exposes only the read-only contract, not marker mutation. */
    public static RevocationReconciliationHttpBoundary boundary() {
        return new RevocationReconciliationMarker();
    }
    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        return !RevocationReconciliationHttpBoundary.matches(request);
    }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        RevocationReconciliationMarker.clear(request);
        if (!environment.getProperty("sixpay.administration.keycloak.enabled", Boolean.class, false)
                || ("POST".equals(request.getMethod())
                    && !environment.getProperty("sixpay.administration.m2m-recovery.maintenance-enabled", Boolean.class, false))) {
            reject(response, 404, "Reconciliation unavailable"); return;
        }
        if (request.getHeader("Authorization") != null) {
            reject(response, 403, "Human ADMIN session required"); return;
        }
        var session = request.getSession(false);
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (session == null || auth == null || !auth.isAuthenticated()) {
            reject(response, 401, "Authentication required"); return;
        }
        if (!(auth instanceof UsernamePasswordAuthenticationToken)
                || !(auth.getPrincipal() instanceof AuthenticatedUser user)
                || !(session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY) instanceof SecurityContext saved)
                || !auth.equals(saved.getAuthentication()) || sessions.currentAuthenticationMethod(request).isEmpty()
                || user.passwordChangeRequired() || sessions.passwordChangeRequired(request)
                || !user.hasAuthority("ROLE_ADMIN")
                || auth.getAuthorities().stream().noneMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))) {
            reject(response, 403, "Human ADMIN session required"); return;
        }
        if ("POST".equals(request.getMethod())) {
        var token = csrf.loadToken(request);
        var headers = java.util.Collections.list(request.getHeaders("X-XSRF-TOKEN"));
        if (token == null || headers.size() != 1 || headers.getFirst().isBlank()
                || !MessageDigest.isEqual(token.getToken().getBytes(StandardCharsets.UTF_8),
                        headers.getFirst().getBytes(StandardCharsets.UTF_8))) {
            reject(response, 403, "CSRF validation failed"); return;
        }
        }
        RevocationReconciliationMarker.mark(request);
        try { chain.doFilter(request, response); }
        finally { RevocationReconciliationMarker.clear(request); }
    }
    private static void reject(HttpServletResponse response, int status, String detail) throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"status\":" + status + ",\"detail\":\"" + detail + "\"}");
    }
}
