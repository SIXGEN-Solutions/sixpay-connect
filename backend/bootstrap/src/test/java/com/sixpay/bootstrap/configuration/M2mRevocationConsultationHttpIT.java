package com.sixpay.bootstrap.configuration;

import com.sixpay.administration.api.PartnerM2mRevocationConsultationController;
import com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase;
import com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.*;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.domain.authentication.AuthenticationMethod;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Actual Security chain, synthetic sessions and mocked consultation. No IAM or database. */
@SpringBootTest(classes = {M2mRevocationReconciliationHttpIT.TestApplication.class,
        PartnerM2mRevocationConsultationController.class},
        webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.config.location=optional:classpath:/v303d1-isolated.yml",
        "sixpay.security.authentication.local.enabled=false",
        "sixpay.security.authentication.oidc.enabled=true",
        "sixpay.security.authentication.ldap.enabled=false",
        "sixpay.security.m2m.strict-entitlements-enabled=false",
        "sixpay.security.m2m.enabled=false",
        "sixpay.administration.keycloak.enabled=true",
        "sixpay.administration.m2m-recovery.maintenance-enabled=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class M2mRevocationConsultationHttpIT extends M2mRevocationD1Support {
    @MockitoBean PartnerM2mRevocationConsultationUseCase consultation;
    private final UUID id = UUID.randomUUID();
    private Operation operation() {
        return new Operation(id, "client", "partner", "corr", "REMOTE_IN_FLIGHT", "UNRESOLVED", 2);
    }
    private MockHttpSession roleSession(String role, boolean restricted) {
        var request = new MockHttpServletRequest();
        sessions.startSession(new AuthenticatedUser("admin", "admin", Set.of(role), restricted),
                restricted ? AuthenticationMethod.LOCAL : AuthenticationMethod.OIDC,
                request, new MockHttpServletResponse());
        SecurityContextHolder.clearContext();
        return (MockHttpSession) request.getSession(false);
    }
    @Test void listWithoutMaintenanceOrCsrf() throws Exception {
        assertChain(true, "securityFilterChain");
        when(consultation.list("client", "partner", 0, 1))
                .thenReturn(new Page(List.of(operation()), 0, 1, 1, 1));
        mvc.perform(get(PATH).session(session(AuthenticationMethod.OIDC).session())
                .param("clientId", "client").param("partnerIdentifier", "partner").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].operationId").value(id.toString()))
                .andExpect(jsonPath("$.totalElements").value(1));
        verify(consultation).list("client", "partner", 0, 1);
        verifyNoInteractions(useCase);
    }
    @Test void detailAndMissingOperation() throws Exception {
        var s = session(AuthenticationMethod.OIDC).session();
        when(consultation.diagnose(id)).thenReturn(Optional.of(new Diagnostic(operation(), false,
                true, true, Observation.UNKNOWN, false)), Optional.empty());
        mvc.perform(get(PATH + "/" + id).session(s)).andExpect(status().isOk())
                .andExpect(jsonPath("$.providerObservation").value("UNKNOWN"))
                .andExpect(jsonPath("$.canReconcile").value(false));
        mvc.perform(get(PATH + "/" + id).session(s)).andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.status").value(404));
        verifyNoInteractions(useCase);
    }
    @Test void anonymousBearerAndRestrictedSessionsRefused() throws Exception {
        for (String path : List.of(PATH, PATH + "/" + id)) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).header("Authorization", "Bearer synthetic-token")).andExpect(status().isForbidden());
            mvc.perform(get(path).session(session(AuthenticationMethod.OIDC).session())
                    .header("Authorization", "Bearer synthetic-token")).andExpect(status().isForbidden());
            mvc.perform(get(path).session(roleSession("ROLE_AUDITOR", false))).andExpect(status().isForbidden());
            mvc.perform(get(path).session(roleSession("ROLE_ADMIN", true))).andExpect(status().isForbidden());
            var missing = session(AuthenticationMethod.OIDC).session();
            missing.removeAttribute("com.sixpay.security.authentication.method");
            mvc.perform(get(path).session(missing)).andExpect(status().isForbidden());
        }
        verifyNoInteractions(consultation, useCase, jwtDecoder);
    }
    @Test void malformedUuidNeverReachesUseCase() throws Exception {
        mvc.perform(get(PATH + "/not-a-uuid").session(session(AuthenticationMethod.OIDC).session()))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(consultation, useCase);
    }
}
