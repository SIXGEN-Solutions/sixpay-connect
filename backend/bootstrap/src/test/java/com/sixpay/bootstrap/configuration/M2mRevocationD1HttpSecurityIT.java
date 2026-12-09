package com.sixpay.bootstrap.configuration;

import com.sixpay.administration.api.PartnerM2mRevocationReconciliationController;
import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase;
import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase.*;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.*;
import com.sixpay.security.application.port.input.PartnerMachineIdentityQueryUseCase;
import com.sixpay.security.application.port.input.RevocationReconciliationHttpBoundary;
import com.sixpay.security.application.port.output.ExternalIdentityResolver;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.authentication.AuthenticatedMachineIdentity;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authentication.RevocationReconciliationSessionFilter;
import com.sixpay.security.domain.authentication.AuthenticationMethod;
import com.sixpay.security.infrastructure.authentication.session.SpringSecuritySessionManager;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Shared fixture: no live provider, no database, no simulated Security boundary. */
abstract class M2mRevocationD1Support {
    static final String PATH = RevocationReconciliationHttpBoundary.PATH;
    static final String KEYCLOAK = "sixpay.administration.keycloak.enabled";
    static final String MAINTENANCE = "sixpay.administration.m2m-recovery.maintenance-enabled";
    static final String BODY = """
        {"clientId":"client","partnerIdentifier":"partner","correlationId":"corr",
        "expectedStatus":"REMOTE_IN_FLIGHT","expectedVersion":2,"priorWorkersStopped":true}
        """;
    static final Command COMMAND = new Command("client", "partner", "corr", "REMOTE_IN_FLIGHT", 2, true);
    @Autowired MockMvc mvc;
    @Autowired SpringSecuritySessionManager sessions;
    @Autowired ApplicationContext context;
    @Autowired Environment environment;
    @MockitoBean JwtDecoder jwtDecoder;
    @MockitoBean ExternalIdentityResolver externalIdentityResolver;
    @MockitoBean SecurityAuditPort securityAuditPort;
    @MockitoBean PartnerMachineIdentityQueryUseCase partnerMachineIdentityQueryUseCase;
    @MockitoBean PartnerM2mRevocationReconciliationUseCase useCase;
    @AfterEach void clearContext() { SecurityContextHolder.clearContext(); }
    record Session(MockHttpSession session, Cookie cookie) {}
    Session session(AuthenticationMethod method) {
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        sessions.startSession(new AuthenticatedUser("d1-admin", "d1-admin", Set.of("ROLE_ADMIN")),
                method, request, response);
        SecurityContextHolder.clearContext();
        var cookie = response.getCookie("XSRF-TOKEN");
        assertNotNull(cookie);
        return new Session((MockHttpSession) request.getSession(false), cookie);
    }
    MockHttpServletRequestBuilder request() { return post(PATH).contentType("application/json").content(BODY); }
    MockHttpServletRequestBuilder authenticated(Session s) {
        return request().session(s.session()).cookie(s.cookie()).header("X-XSRF-TOKEN", s.cookie().getValue());
    }
    void assertChain(boolean approved, String beanName) {
        var chains = context.getBeansOfType(SecurityFilterChain.class);
        assertEquals(Set.of(beanName), chains.keySet());
        assertEquals(approved, chains.get(beanName).getFilters().stream()
                .anyMatch(RevocationReconciliationSessionFilter.class::isInstance));
    }
    void assertDisabled() throws Exception {
        assertChain(true, "securityFilterChain");
        assertTrue(context.getBeansOfType(PartnerM2mRevocationReconciliationController.class).isEmpty());
        mvc.perform(authenticated(session(AuthenticationMethod.OIDC)))
                .andExpect(status().isNotFound()).andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404));
        verifyNoInteractions(useCase, jwtDecoder, externalIdentityResolver);
    }
    void assertAcceptedSession(AuthenticationMethod method) throws Exception {
        assertChain(true, "securityFilterChain");
        when(useCase.reconcile(COMMAND)).thenReturn(new Result("client", "partner", "corr",
                ProviderConfinement.DISABLED, false, true, true, "COMPLETED", "COMPLETED", 4));
        mvc.perform(authenticated(session(method))).andExpect(status().isOk())
                .andExpect(jsonPath("$.providerConfinement").value("DISABLED"))
                .andExpect(jsonPath("$.machineAssociationEnabled").value(false))
                .andExpect(jsonPath("$.emergencyRevoked").value(true))
                .andExpect(jsonPath("$.revocationReserved").value(true))
                .andExpect(jsonPath("$.revocationStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.lifecycleStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.lifecycleVersion").value(4))
                .andExpect(jsonPath("$.keycloakEnabled").doesNotExist());
        verify(useCase).reconcile(COMMAND);
        verifyNoInteractions(jwtDecoder, externalIdentityResolver);
    }
    Jwt adminJwt() {
        var now = Instant.now();
        return Jwt.withTokenValue("d1-admin-bearer").header("alg", "RS256")
                .subject("d1-bearer-admin").issuedAt(now).expiresAt(now.plusSeconds(300))
                .claim("roles", List.of("ADMIN")).build();
    }
}

@SpringBootTest(classes = {M2mRevocationReconciliationHttpIT.TestApplication.class},
        webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.config.location=optional:classpath:/v303d1-isolated.yml",
        "sixpay.security.authentication.local.enabled=false",
        "sixpay.security.authentication.oidc.enabled=true",
        "sixpay.security.authentication.ldap.enabled=false",
        "sixpay.security.m2m.strict-entitlements-enabled=false",
        "sixpay.security.m2m.enabled=false",
        "sixpay.administration.keycloak.enabled=true",
        "sixpay.administration.m2m-recovery.maintenance-enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles({"test"})
class M2mRevocationD1HttpSecurityIT extends M2mRevocationD1Support {
    @Test void localEstablishedSessionIsAccepted() throws Exception { assertAcceptedSession(AuthenticationMethod.LOCAL); }
    @Test void oidcEstablishedSessionIsAccepted() throws Exception { assertAcceptedSession(AuthenticationMethod.OIDC); }
    @Test void ldapEstablishedSessionIsAccepted() throws Exception { assertAcceptedSession(AuthenticationMethod.LDAP); }
    @Test void machinePrincipalCannotBeReinterpretedAsHumanAdmin() throws Exception {
        assertChain(true, "securityFilterChain");
        var s = session(AuthenticationMethod.OIDC);
        var machine = SecurityContextHolder.createEmptyContext();
        machine.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AuthenticatedMachineIdentity("d1-machine"), null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        s.session().setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, machine);
        mvc.perform(authenticated(s)).andExpect(status().isForbidden());
        verifyNoInteractions(useCase, jwtDecoder, externalIdentityResolver);
    }
    @Test void csrfCookieWithoutHeaderIsRejected() throws Exception {
        var s = session(AuthenticationMethod.OIDC);
        mvc.perform(request().session(s.session()).cookie(s.cookie())).andExpect(status().isForbidden());
        verifyNoInteractions(useCase);
    }
    @Test void csrfHeaderWithoutCookieIsRejected() throws Exception {
        var s = session(AuthenticationMethod.OIDC);
        mvc.perform(request().session(s.session()).header("X-XSRF-TOKEN", s.cookie().getValue()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(useCase);
    }
    @Test void duplicateCsrfHeadersAreRejected() throws Exception {
        var s = session(AuthenticationMethod.OIDC);
        mvc.perform(request().session(s.session()).cookie(s.cookie())
                .header("X-XSRF-TOKEN", s.cookie().getValue(), s.cookie().getValue()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(useCase);
    }
    @Test void nonBearerAuthorizationHeaderIsRejected() throws Exception {
        mvc.perform(authenticated(session(AuthenticationMethod.OIDC)).header("Authorization", "Basic synthetic"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(useCase, jwtDecoder);
    }
    @Test void contradictoryProviderEvidenceIsConflict() throws Exception {
        when(useCase.reconcile(COMMAND)).thenThrow(new ProofException(Failure.CONTRADICTORY_EVIDENCE));
        mvc.perform(authenticated(session(AuthenticationMethod.OIDC))).andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(409));
        verify(useCase).reconcile(COMMAND);
    }
    @Test void uncertainOutcomeIsSanitizedAndNotRetried() throws Exception {
        when(useCase.reconcile(COMMAND)).thenThrow(new IllegalStateException("synthetic-private-diagnostic"));
        mvc.perform(authenticated(session(AuthenticationMethod.OIDC))).andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.detail").value("Reconciliation unavailable or uncertain; inspect durable state before retry"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("synthetic-private-diagnostic"))));
        verify(useCase).reconcile(COMMAND);
        verifyNoMoreInteractions(useCase);
    }
}
