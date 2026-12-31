package com.sixpay.administration.api;

import com.sixpay.administration.application.model.PartnerM2mProvisioningView;
import com.sixpay.administration.application.port.input.PartnerM2mProvisioningUseCase;
import com.sixpay.administration.infrastructure.keycloak.KeycloakM2mAdminException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;

import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@TestPropertySource(properties = "sixpay.administration.keycloak.enabled=true")
@WebMvcTest({PartnerM2mProvisioningController.class,
        PartnerM2mProvisioningApiExceptionHandler.class})
@ContextConfiguration(classes = {PartnerM2mProvisioningController.class,
        PartnerM2mProvisioningApiExceptionHandler.class,
        PartnerM2mProvisioningControllerTest.SecurityTestConfiguration.class})
class PartnerM2mProvisioningControllerTest {
    private static final String PATH = "/internal/api/v1/administration/m2m-provisioning";
    private static final String BODY = """
            {"clientId":"machine-1","partnerIdentifier":"PARTNER-1","correlationId":"corr-1"}
            """;

    @Autowired MockMvc mvc;
    @MockitoBean PartnerM2mProvisioningUseCase provisioning;

    @Test void anonymousRequestRejected() throws Exception {
        mvc.perform(post(PATH).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(provisioning);
    }

    @Test @WithMockUser(roles = "AUDITOR") void nonAdminRejected() throws Exception {
        mvc.perform(post(PATH).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        verifyNoInteractions(provisioning);
    }

    @Test @WithMockUser(roles = "ADMIN") void adminGetsDisabledSafeView() throws Exception {
        when(provisioning.provisionDisabled("machine-1", "PARTNER-1", "corr-1"))
                .thenReturn(new PartnerM2mProvisioningView("machine-1", "PARTNER-1", false, false));
        mvc.perform(post(PATH).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clientId").value("machine-1"))
                .andExpect(jsonPath("$.keycloakEnabled").value(false))
                .andExpect(jsonPath("$.machineAssociationEnabled").value(false))
                .andExpect(jsonPath("$.clientSecret").doesNotExist());
        verify(provisioning).provisionDisabled("machine-1", "PARTNER-1", "corr-1");
    }

    @Test @WithMockUser(roles = "ADMIN") void invalidPayloadNeverInvokesUseCase() throws Exception {
        mvc.perform(post(PATH).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientId\":\"\",\"partnerIdentifier\":\"PARTNER-1\",\"correlationId\":\"c\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(provisioning);
    }

    @Test @WithMockUser(roles = "ADMIN") void uncertainProviderOutcomeIs503AndSanitized() throws Exception {
        when(provisioning.provisionDisabled("machine-1", "PARTNER-1", "corr-1"))
                .thenThrow(new KeycloakM2mAdminException(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME));
        mvc.perform(post(PATH).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Provisioning outcome requires reconciliation"));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    static class SecurityTestConfiguration { }
}
