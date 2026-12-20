package com.sixpay.bootstrap.configuration;

import com.sixpay.administration.api.PartnerM2mRevocationReconciliationController;
import com.sixpay.security.config.OidcSecurityConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = {M2mRevocationReconciliationHttpIT.TestApplication.class, OidcSecurityConfiguration.class},
        webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = {
        "spring.config.location=optional:classpath:/v303d1-isolated.yml",
        "sixpay.security.authentication.local.enabled=false",
        "sixpay.security.authentication.oidc.enabled=true",
        "sixpay.security.authentication.ldap.enabled=false",
        "sixpay.security.m2m.strict-entitlements-enabled=false",
        "sixpay.security.m2m.enabled=false",
        "sixpay.administration.keycloak.enabled=true",
        "sixpay.administration.m2m-recovery.maintenance-enabled=true",
        "sixpay.security.authentication-mode=OIDC"})
@AutoConfigureMockMvc
@ActiveProfiles({"test"})
class M2mRevocationD1LegacyOidcIT extends M2mRevocationD1Support {
    @Test void actualAlternateChainCannotAuthorizeReconciliation() throws Exception {
        assertChain(false, "oidcSecurityFilterChain");
        assertEquals(1, context.getBeansOfType(PartnerM2mRevocationReconciliationController.class).size());
        when(jwtDecoder.decode("d1-admin-bearer")).thenReturn(adminJwt());
        mvc.perform(request().header("Authorization", "Bearer d1-admin-bearer")).andExpect(status().isForbidden());
        verify(jwtDecoder).decode("d1-admin-bearer");
        verifyNoInteractions(useCase, externalIdentityResolver);
    }
}
