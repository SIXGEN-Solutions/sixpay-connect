package com.sixpay.bootstrap.configuration;

import com.sixpay.security.infrastructure.authentication.machine.M2mJwtAuthenticationFilter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = {M2mRevocationReconciliationHttpIT.TestApplication.class},
        webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.config.location=optional:classpath:/v303d1-isolated.yml",
        "sixpay.security.authentication.local.enabled=false",
        "sixpay.security.authentication.oidc.enabled=true",
        "sixpay.security.authentication.ldap.enabled=false",
        "sixpay.security.m2m.strict-entitlements-enabled=false",
        "sixpay.security.m2m.enabled=true",
        "sixpay.administration.keycloak.enabled=true",
        "sixpay.administration.m2m-recovery.maintenance-enabled=true",
        "sixpay.security.m2m.issuer-uri=https://d1.invalid/realm",
        "sixpay.security.m2m.jwk-set-uri=http://127.0.0.1:1/jwks",
        "sixpay.security.m2m.audience=sixpay-api"})
@AutoConfigureMockMvc
@ActiveProfiles({"test"})
class M2mRevocationD1M2mRuntimeIT extends M2mRevocationD1Support {
    @Test void enabledM2mRuntimeStillRejectsBearerBeforeHumanDecoder() throws Exception {
        assertChain(true, "securityFilterChain");
        assertTrue(context.getBean(SecurityFilterChain.class).getFilters().stream()
                .anyMatch(M2mJwtAuthenticationFilter.class::isInstance));
        mvc.perform(request().header("Authorization", "Bearer d1-machine-token"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(useCase, jwtDecoder, externalIdentityResolver);
    }
}
