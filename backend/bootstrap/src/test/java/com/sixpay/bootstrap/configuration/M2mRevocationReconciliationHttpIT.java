package com.sixpay.bootstrap.configuration;

import com.sixpay.administration.api.PartnerM2mRevocationReconciliationController;
import com.sixpay.administration.api.PartnerM2mRevocationReconciliationApiExceptionHandler;
import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase;
import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase.*;
import com.sixpay.administration.application.port.input.RevocationReconciliationConflictException;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.*;
import com.sixpay.security.application.port.input.PartnerMachineIdentityQueryUseCase;
import com.sixpay.security.application.port.output.ExternalIdentityResolver;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.application.port.input.RevocationReconciliationHttpBoundary;
import com.sixpay.security.domain.authentication.AuthenticationMethod;
import com.sixpay.security.infrastructure.authentication.session.SpringSecuritySessionManager;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import java.util.Set;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = M2mRevocationReconciliationHttpIT.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "sixpay.security.authentication.local.enabled=false",
        "sixpay.security.authentication.oidc.enabled=true",
        "sixpay.administration.keycloak.enabled=true",
        "sixpay.administration.m2m-recovery.maintenance-enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class M2mRevocationReconciliationHttpIT {
    private static final String PATH = RevocationReconciliationHttpBoundary.PATH;
    private static final String BODY = """
        {"clientId":"client","partnerIdentifier":"partner","correlationId":"corr",
        "expectedStatus":"REMOTE_IN_FLIGHT","expectedVersion":2}
        """;
    private static final Command COMMAND = new Command("client", "partner", "corr", "REMOTE_IN_FLIGHT", 2);
    @Autowired MockMvc mvc;
    @Autowired SpringSecuritySessionManager sessions;
    @MockitoBean JwtDecoder jwtDecoder;
    @MockitoBean ExternalIdentityResolver externalIdentityResolver;
    @MockitoBean SecurityAuditPort securityAuditPort;
    @MockitoBean PartnerMachineIdentityQueryUseCase partnerMachineIdentityQueryUseCase;
    @MockitoBean PartnerM2mRevocationReconciliationUseCase useCase;
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    record Session(MockHttpSession session, Cookie cookie) {}
    private Session session(String role, boolean restricted) {
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        sessions.startSession(new AuthenticatedUser("http-admin", "http-admin", Set.of(role), restricted),
                restricted ? AuthenticationMethod.LOCAL : AuthenticationMethod.OIDC, request, response);
        SecurityContextHolder.clearContext();
        return new Session((MockHttpSession) request.getSession(false), response.getCookie("XSRF-TOKEN"));
    }
    private MockHttpServletRequestBuilder request(String body) { return post(PATH).contentType("application/json").content(body); }
    private MockHttpServletRequestBuilder authenticated(Session s, String body) {
        return request(body).session(s.session()).cookie(s.cookie()).header("X-XSRF-TOKEN", s.cookie().getValue());
    }
    @Test void anonymousIsUnauthorized() throws Exception {
        mvc.perform(request(BODY)).andExpect(status().isUnauthorized()).andExpect(content().contentTypeCompatibleWith("application/problem+json"));
        verifyNoInteractions(useCase);
    }
    @Test void bearerOnlyIsForbiddenBeforeDecoder() throws Exception {
        mvc.perform(request(BODY).header("Authorization", "Bearer synthetic-token")).andExpect(status().isForbidden());
        verifyNoInteractions(useCase, jwtDecoder);
    }
    @Test void mixedSessionAndBearerIsForbidden() throws Exception {
        mvc.perform(authenticated(session("ROLE_ADMIN", false), BODY).header("Authorization", "Bearer synthetic-token")).andExpect(status().isForbidden());
        verifyNoInteractions(useCase, jwtDecoder);
    }
    @Test void missingCsrfIsForbidden() throws Exception {
        var s = session("ROLE_ADMIN", false);
        mvc.perform(request(BODY).session(s.session()).cookie(s.cookie())).andExpect(status().isForbidden());
        verifyNoInteractions(useCase);
    }
    @Test void wrongCsrfIsForbidden() throws Exception {
        var s = session("ROLE_ADMIN", false);
        mvc.perform(request(BODY).session(s.session()).cookie(s.cookie()).header("X-XSRF-TOKEN", "wrong")).andExpect(status().isForbidden());
        verifyNoInteractions(useCase);
    }
    @Test void auditorIsForbidden() throws Exception {
        mvc.perform(authenticated(session("ROLE_AUDITOR", false), BODY)).andExpect(status().isForbidden());
        verifyNoInteractions(useCase);
    }
    @Test void restrictedAdminIsForbidden() throws Exception {
        mvc.perform(authenticated(session("ROLE_ADMIN", true), BODY)).andExpect(status().isForbidden());
        verifyNoInteractions(useCase);
    }
    @Test void sessionWithoutAuthenticationMethodIsForbidden() throws Exception {
        var s = session("ROLE_ADMIN", false);
        s.session().removeAttribute("com.sixpay.security.authentication.method");
        mvc.perform(authenticated(s, BODY)).andExpect(status().isForbidden()); verifyNoInteractions(useCase);
    }
    @Test void validSessionMapsCommittedResult() throws Exception {
        when(useCase.reconcile(COMMAND)).thenReturn(new Result("client","partner","corr",ProviderConfinement.ABSENT,false,true,true,"COMPLETED","COMPLETED",4));
        mvc.perform(authenticated(session("ROLE_ADMIN", false), BODY)).andExpect(status().isOk())
                .andExpect(jsonPath("$.providerConfinement").value("ABSENT"))
                .andExpect(jsonPath("$.lifecycleVersion").value(4)).andExpect(jsonPath("$.keycloakEnabled").doesNotExist());
        verify(useCase).reconcile(COMMAND);
    }
    @Test void malformedCommandsNeverReachUseCase() throws Exception {
        var s = session("ROLE_ADMIN", false);
        for (String body : new String[]{BODY.replace("2}", "2.0}"), BODY.replace("2}", "9223372036854775807}"),
                BODY.replace("2}", "2,\"priorWorkersStopped\":true}"), BODY.replace("2}", "2,\"priorWorkersStopped\":false}"), BODY.replace("\"clientId\":", "\"extra\":0,\"clientId\":"),
                BODY.replace("\"clientId\":", "\"clientId\":\"other\",\"clientId\":"), BODY + " {}", "null"}) {
            mvc.perform(authenticated(s, body)).andExpect(status().isBadRequest());
        }
        verifyNoInteractions(useCase);
    }
    @Test void conflictIsSanitized() throws Exception {
        when(useCase.reconcile(COMMAND)).thenThrow(new RevocationReconciliationConflictException("private diagnostic"));
        mvc.perform(authenticated(session("ROLE_ADMIN", false), BODY)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Reconciliation conflict; inspect durable state"));
        verify(useCase).reconcile(COMMAND);
    }
    @Test void providerAuthorizationIsBadGateway() throws Exception {
        when(useCase.reconcile(COMMAND)).thenThrow(new ProofException(Failure.PROVIDER_FORBIDDEN));
        mvc.perform(authenticated(session("ROLE_ADMIN", false), BODY)).andExpect(status().isBadGateway());
    }
    @Test void insufficientEvidenceIsUnavailable() throws Exception {
        when(useCase.reconcile(COMMAND)).thenThrow(new ProofException(Failure.INDEPENDENT_EVIDENCE_UNAVAILABLE));
        mvc.perform(authenticated(session("ROLE_ADMIN", false), BODY)).andExpect(status().isServiceUnavailable());
        verify(useCase).reconcile(COMMAND);
    }
    @Configuration(proxyBeanMethods = false)
    // Keep the real Security auto-configuration and isolate unrelated business modules.
    @EnableAutoConfiguration(
            exclude = {
                    DataSourceAutoConfiguration.class,
                    HibernateJpaAutoConfiguration.class,
                    DataJpaRepositoriesAutoConfiguration.class
            },
            excludeName = {
                    "com.sixpay.accounting.configuration.AccountingModuleConfiguration",
                    "com.sixpay.customer.configuration.CustomerModuleConfiguration",
                    "com.sixpay.partner.configuration.PartnerModuleConfiguration",
                    "com.sixpay.payment.configuration.PaymentModuleConfiguration",
                    "com.sixpay.integration.configuration.IntegrationAutoConfiguration",
                    "com.sixpay.integration.kafka.configuration.IntegrationKafkaAutoConfiguration",
                    "com.sixpay.integration.configuration.InternalMessagingAutoConfiguration",
                    "com.sixpay.integration.configuration.KafkaMessagingAutoConfiguration",
                    "com.sixpay.integration.configuration.OutboxRelayAutoConfiguration",
                    "com.sixpay.notification.configuration.NotificationPersistenceAutoConfiguration",
                    "com.sixpay.notification.configuration.NotificationEmailAutoConfiguration",
                    "com.sixpay.notification.configuration.NotificationRetryPolicyAutoConfiguration",
                    "com.sixpay.notification.configuration.NotificationApplicationAutoConfiguration",
                    "com.sixpay.notification.configuration.NotificationRetryAutoConfiguration",
                    "com.sixpay.notification.configuration.NotificationMessagingAutoConfiguration",
                    "com.sixpay.notification.configuration.OperationalNotificationPersistenceAutoConfiguration",
                    "com.sixpay.notification.configuration.OperationalNotificationEmailAutoConfiguration",
                    "com.sixpay.notification.configuration.OperationalNotificationApplicationAutoConfiguration",
                    "com.sixpay.notification.configuration.OperationalNotificationOperationsAutoConfiguration",
                    "com.sixpay.notification.configuration.OperationalNotificationRetryAutoConfiguration"
            }
    )
    @Import({PartnerM2mRevocationReconciliationController.class, PartnerM2mRevocationReconciliationApiExceptionHandler.class})
    static class TestApplication {}
}
