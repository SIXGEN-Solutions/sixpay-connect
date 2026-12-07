package com.sixpay.security.configuration;

import com.sixpay.security.application.port.input.M2mEntitlementAuthorizationUseCase;
import com.sixpay.security.application.port.input.PartnerMachineIdentityQueryUseCase;
import com.sixpay.security.application.port.output.ExternalIdentityResolver;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.infrastructure.authentication.machine.M2mJwtAuthenticationFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real default Spring filter chain; persistence and human IdP boundaries are mocked.
 * JWT cryptography / actual provider and Payment interoperability are separate proofs. */
@SpringBootTest(classes = SixpaySecurityAutoConfigurationTest.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "sixpay.security.authentication.local.enabled=false",
                "sixpay.security.authentication.oidc.enabled=true",
                "sixpay.security.m2m.enabled=true",
                "sixpay.security.m2m.strict-entitlements-enabled=true",
                "sixpay.security.m2m.issuer-uri=http://127.0.0.1:8180/realms/test",
                "sixpay.security.m2m.jwk-set-uri=http://127.0.0.1:8180/realms/test/protocol/openid-connect/certs",
                "sixpay.security.m2m.audience=sixpay-api"
        })
@AutoConfigureMockMvc
@ActiveProfiles({"test", "m2m-local"})
class M2mStrictRuntimeConfigurationTest {
    @Autowired List<SecurityFilterChain> chains;
    @Autowired MockMvc mvc;
    @MockitoBean JwtDecoder jwtDecoder;
    @MockitoBean ExternalIdentityResolver externalIdentityResolver;
    @MockitoBean PartnerMachineIdentityQueryUseCase partnerMachineIdentityQueryUseCase;
    @MockitoBean SecurityAuditPort securityAuditPort;
    @MockitoBean M2mEntitlementAuthorizationUseCase authorization;

    @Test void actualChainContainsStrictFilterWithInjectedAuthority() {
        assertEquals(1, chains.size());
        var filters = chains.getFirst().getFilters().stream()
                .filter(M2mJwtAuthenticationFilter.class::isInstance)
                .map(M2mJwtAuthenticationFilter.class::cast).toList();
        assertEquals(1, filters.size());
        assertTrue(filters.getFirst().usesAuthoritativeEntitlements());
        assertSame(authorization, ReflectionTestUtils.getField(filters.getFirst(), "entitlementAuthorization"));
    }

    @Test void missingBearerRemains401AndHumanHealthRemainsAvailable() throws Exception {
        mvc.perform(get("/api/v1/payments/PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        verifyNoInteractions(authorization);
    }

    @Test void strictConstructionNeverFallsBackWhenPortIsMissing() {
        @SuppressWarnings("unchecked")
        ObjectProvider<M2mEntitlementAuthorizationUseCase> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenThrow(new NoSuchBeanDefinitionException(M2mEntitlementAuthorizationUseCase.class));
        assertThrows(NoSuchBeanDefinitionException.class, () ->
                SixpaySecurityAutoConfiguration.createM2mFilter(jwtDecoder, true, provider));
    }

    @Test void legacyConstructionDoesNotRequireAuthority() {
        @SuppressWarnings("unchecked")
        ObjectProvider<M2mEntitlementAuthorizationUseCase> provider = mock(ObjectProvider.class);
        assertFalse(SixpaySecurityAutoConfiguration.createM2mFilter(jwtDecoder, false, provider)
                .usesAuthoritativeEntitlements());
        verifyNoInteractions(provider);
    }

    @Test void startupGuardRejectsInconsistentProfilesAndDisabledM2m() {
        var env = new MockEnvironment();
        env.setActiveProfiles("m2m-local");
        assertDoesNotThrow(() -> SixpaySecurityAutoConfiguration.verifyStrictM2mRuntime(env, true, chains));
        assertThrows(IllegalStateException.class, () ->
                SixpaySecurityAutoConfiguration.verifyStrictM2mRuntime(env, false, chains));
        for (String profile : List.of("production", "preproduction", "dev", "standalone")) {
            env.setActiveProfiles("m2m-local", profile);
            assertThrows(IllegalStateException.class, () ->
                    SixpaySecurityAutoConfiguration.verifyStrictM2mRuntime(env, true, chains));
        }
        env.setActiveProfiles("test");
        assertThrows(IllegalStateException.class, () ->
                SixpaySecurityAutoConfiguration.verifyStrictM2mRuntime(env, true, chains));
    }

    @Test void startupGuardRejectsMissingLegacyOrMultipleChains() {
        var env = new MockEnvironment();
        env.setActiveProfiles("m2m-local");
        var alternate = mock(SecurityFilterChain.class);
        when(alternate.getFilters()).thenReturn(List.of());
        assertThrows(IllegalStateException.class, () ->
                SixpaySecurityAutoConfiguration.verifyStrictM2mRuntime(env, true, List.of()));
        assertThrows(IllegalStateException.class, () ->
                SixpaySecurityAutoConfiguration.verifyStrictM2mRuntime(env, true, List.of(alternate)));
        when(alternate.getFilters()).thenReturn(List.of(new M2mJwtAuthenticationFilter(jwtDecoder)));
        assertThrows(IllegalStateException.class, () ->
                SixpaySecurityAutoConfiguration.verifyStrictM2mRuntime(env, true, List.of(alternate)));
        assertThrows(IllegalStateException.class, () ->
                SixpaySecurityAutoConfiguration.verifyStrictM2mRuntime(env, true, List.of(chains.getFirst(), alternate)));
    }
}
