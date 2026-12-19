package com.sixpay.security.configuration;

import com.sixpay.security.api.controller.AuthenticationSessionController;
import com.sixpay.security.api.controller.LdapAuthenticationController;
import com.sixpay.security.api.error.LdapAuthenticationExceptionHandler;
import com.sixpay.security.application.port.input.*;
import com.sixpay.security.application.port.output.DirectoryUserLookupPort;
import com.sixpay.security.application.port.output.ExternalIdentityResolver;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.application.service.CurrentSessionService;
import com.sixpay.security.application.service.DirectoryUserLookupService;
import com.sixpay.security.application.service.DisabledDirectoryUserLookupService;
import com.sixpay.security.application.service.LdapCanonicalAuthenticationService;
import com.sixpay.security.authentication.CurrentUserProvider;
import com.sixpay.security.authentication.SecurityContextCurrentUserProvider;
import com.sixpay.security.infrastructure.authentication.ldap.ActiveDirectoryDirectoryUserLookupAdapter;
import com.sixpay.security.infrastructure.authentication.ldap.ActiveDirectoryLdapAuthenticationAdapter;
import com.sixpay.security.infrastructure.authentication.oidc.OidcAuthenticationAdapter;
import com.sixpay.security.infrastructure.authentication.machine.M2mJwtAuthenticationFilter;
import com.sixpay.security.infrastructure.authentication.session.RestrictedLocalSessionFilter;
import com.sixpay.security.infrastructure.authentication.session.SpringSecuritySessionManager;
import com.sixpay.security.infrastructure.authentication.subscription.TresorPaySubscriptionKeyFilter;
import com.sixpay.security.jwt.SixpayJwtAuthoritiesConverter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.ExceptionTranslationFilter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.context.DelegatingSecurityContextRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.util.matcher.RequestMatcher;

@AutoConfiguration
@EnableMethodSecurity
@EnableConfigurationProperties({
        AuthenticationCapabilitiesProperties.class,
        AuthenticationProviderPolicyProperties.class,
        TresorPaySubscriptionKeyProperties.class
})
@Import({
        LocalAuthenticationConfiguration.class,
        IdentityLinkingConfiguration.class,
        PartnerMachineIdentityConfiguration.class,
        AuthenticationSessionController.class,
        LdapAuthenticationController.class,
        LdapAuthenticationExceptionHandler.class
})
@ConditionalOnClass({
        HttpSecurity.class,
        Jwt.class
})
@ConditionalOnWebApplication(
        type =
                ConditionalOnWebApplication.Type.SERVLET
)
public class SixpaySecurityAutoConfiguration {

    @Bean
    com.sixpay.security.application.port.input.RevocationReconciliationHttpBoundary revocationReconciliationHttpBoundary() {
        return com.sixpay.security.authentication.RevocationReconciliationSessionFilter.boundary();
    }

    @Bean
    @ConditionalOnMissingBean(AuthenticationProviderPolicyValidator.class)
    AuthenticationProviderPolicyValidator authenticationProviderPolicyValidator(
            AuthenticationCapabilitiesProperties capabilities,
            AuthenticationProviderPolicyProperties policy
    ) {
        return new AuthenticationProviderPolicyValidator(capabilities, policy);
    }

    @Bean
    @ConditionalOnMissingBean
    SixpayJwtAuthoritiesConverter
    sixpayJwtAuthoritiesConverter() {
        return new SixpayJwtAuthoritiesConverter();
    }

    @Bean
    @ConditionalOnMissingBean(
            JwtAuthenticationConverter.class
    )
    JwtAuthenticationConverter
    jwtAuthenticationConverter(
            SixpayJwtAuthoritiesConverter
                    authoritiesConverter
    ) {
        JwtAuthenticationConverter converter =
                new JwtAuthenticationConverter();

        converter
                .setJwtGrantedAuthoritiesConverter(
                        authoritiesConverter
                );

        return converter;
    }

    @Bean
    @ConditionalOnMissingBean(
            OidcAuthenticationAdapter.class
    )
    @ConditionalOnProperty(
            prefix =
                    "sixpay.security.authentication.oidc",
            name = "enabled",
            havingValue = "true"
    )
    OidcAuthenticationAdapter
    oidcAuthenticationAdapter(
            ExternalIdentityResolver
                    externalIdentityResolver,
            SecurityAuditPort auditPort
    ) {
        return new OidcAuthenticationAdapter(
                externalIdentityResolver,
                auditPort
        );
    }

    @Bean
    @ConditionalOnMissingBean(ActiveDirectoryDirectoryUserLookupAdapter.class)
    @ConditionalOnProperty(
            prefix = "sixpay.security.authentication.ldap",
            name = "enabled",
            havingValue = "true"
    )
    ActiveDirectoryDirectoryUserLookupAdapter
    activeDirectoryDirectoryUserLookupAdapter(
            AuthenticationCapabilitiesProperties properties
    ) {
        return new ActiveDirectoryDirectoryUserLookupAdapter(
                properties.ldap()
        );
    }

    @Bean
    @ConditionalOnMissingBean(DirectoryUserLookupPort.class)
    @ConditionalOnProperty(
            prefix = "sixpay.security.authentication.ldap",
            name = "enabled",
            havingValue = "true"
    )
    DirectoryUserLookupPort directoryUserLookupPort(
            ActiveDirectoryDirectoryUserLookupAdapter adapter
    ) {
        return adapter;
    }

    @Bean
    @ConditionalOnMissingBean(DirectoryUserLookupUseCase.class)
    @ConditionalOnProperty(
            prefix = "sixpay.security.authentication.ldap",
            name = "enabled",
            havingValue = "true"
    )
    DirectoryUserLookupUseCase directoryUserLookupUseCase(
            DirectoryUserLookupPort lookupPort
    ) {
        return new DirectoryUserLookupService(lookupPort);
    }

    @Bean
    @ConditionalOnMissingBean(DirectoryUserLookupUseCase.class)
    @ConditionalOnProperty(
            prefix = "sixpay.security.authentication.ldap",
            name = "enabled",
            havingValue = "false",
            matchIfMissing = true
    )
    DirectoryUserLookupUseCase disabledDirectoryUserLookupUseCase() {
        return new DisabledDirectoryUserLookupService();
    }

    @Bean
    @ConditionalOnMissingBean(
            AuthenticateLdapIdentityUseCase.class
    )
    @ConditionalOnProperty(
            prefix =
                    "sixpay.security.authentication.ldap",
            name = "enabled",
            havingValue = "true"
    )
    AuthenticateLdapIdentityUseCase
    ldapAuthenticationProvider(
            AuthenticationCapabilitiesProperties properties,
            ActiveDirectoryDirectoryUserLookupAdapter directoryLookup
    ) {
        return new ActiveDirectoryLdapAuthenticationAdapter(
                properties.ldap(),
                directoryLookup
        );
    }

    @Bean
    @ConditionalOnMissingBean(AuthenticateLdapUserUseCase.class)
    @ConditionalOnProperty(
            prefix = "sixpay.security.authentication.ldap",
            name = "enabled",
            havingValue = "true"
    )
    AuthenticateLdapUserUseCase authenticateLdapUserUseCase(
            AuthenticateLdapIdentityUseCase ldapAuthentication,
            ExternalIdentityResolver identityResolver
    ) {
        return new LdapCanonicalAuthenticationService(
                ldapAuthentication,
                identityResolver
        );
    }

    @Bean
    @ConditionalOnMissingBean(
            CurrentUserProvider.class
    )
    CurrentUserProvider
    currentUserProvider() {
        return new SecurityContextCurrentUserProvider();
    }

    @Bean
    @ConditionalOnMissingBean(
            GetCurrentSessionUseCase.class
    )
    GetCurrentSessionUseCase
    getCurrentSessionUseCase(
            CurrentUserProvider
                    currentUserProvider
    ) {
        return new CurrentSessionService(
                currentUserProvider
        );
    }

    @Bean
    @ConditionalOnMissingBean(
            SecurityContextRepository.class
    )
    SecurityContextRepository
    securityContextRepository() {
        return new DelegatingSecurityContextRepository(
                new RequestAttributeSecurityContextRepository(),
                new HttpSessionSecurityContextRepository()
        );
    }

    @Bean
    @ConditionalOnMissingBean(
            CsrfTokenRepository.class
    )
    CsrfTokenRepository
    csrfTokenRepository() {
        CookieCsrfTokenRepository repository =
                CookieCsrfTokenRepository
                        .withHttpOnlyFalse();

        repository.setCookieCustomizer(
                cookie ->
                        cookie.path("/")
                                .sameSite("Strict")
        );

        return repository;
    }

    @Bean
    @ConditionalOnMissingBean(
            SpringSecuritySessionManager.class
    )
    SpringSecuritySessionManager
    securitySessionManager(
            SecurityContextRepository
                    securityContextRepository,
            CsrfTokenRepository
                    csrfTokenRepository
    ) {
        return new SpringSecuritySessionManager(
                securityContextRepository,
                csrfTokenRepository
        );
    }

    @Bean
    @ConditionalOnMissingBean(
            RestrictedLocalSessionFilter.class
    )
    RestrictedLocalSessionFilter
    restrictedLocalSessionFilter(
            SpringSecuritySessionManager
                    sessionManager
    ) {
        return new RestrictedLocalSessionFilter(
                sessionManager
        );
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(
            prefix = "sixpay.security.tresorpay.subscription-key",
            name = "enabled",
            havingValue = "true"
    )
    TresorPaySubscriptionKeyFilter
    tresorPaySubscriptionKeyFilter(
            TresorPaySubscriptionKeyProperties properties,
            SecurityAuditPort securityAuditPort
    ) {
        AuditingAuthenticationEntryPoint entryPoint =
                new AuditingAuthenticationEntryPoint(securityAuditPort);

        return new TresorPaySubscriptionKeyFilter(
                candidate -> properties.value().equals(candidate),
                entryPoint
        );
    }

    static M2mJwtAuthenticationFilter createM2mFilter(JwtDecoder decoder,
            boolean strictEntitlementsEnabled,
            ObjectProvider<M2mEntitlementAuthorizationUseCase> authorizationProvider) {
        // getObject intentionally fails on missing or ambiguous authority; no fallback.
        return strictEntitlementsEnabled
                ? new M2mJwtAuthenticationFilter(decoder, authorizationProvider.getObject())
                : new M2mJwtAuthenticationFilter(decoder);
    }

    @Bean
    SmartInitializingSingleton strictM2mRuntimeGuard(
            ObjectProvider<SecurityFilterChain> chains,
            @Value("${sixpay.security.m2m.enabled:false}") boolean m2mEnabled,
            @Value("${sixpay.security.m2m.strict-entitlements-enabled:false}") boolean strictEntitlementsEnabled) {
        // Independent of the conditional default chain: detect alternate chains too.
        // Use the same Boolean conversion as the chain, including environment overrides.
        return () -> {
            if (strictEntitlementsEnabled) {
                verifyStrictM2mRuntime(m2mEnabled, chains.stream().toList());
            }
        };
    }

    static void verifyStrictM2mRuntime(boolean m2mEnabled,
            java.util.List<SecurityFilterChain> chains) {

        if (!m2mEnabled) {
            throw new IllegalStateException(
                    "Strict M2M requires M2M to be enabled");
        }
        // The current approved default assembly has exactly one chain. Reject
        // alternative/multiple chains instead of assuming their matching order.
        if (chains.size() != 1) {
            throw new IllegalStateException("Strict M2M requires exactly one security filter chain");
        }
        var filters = chains.getFirst().getFilters().stream()
                .filter(M2mJwtAuthenticationFilter.class::isInstance)
                .map(M2mJwtAuthenticationFilter.class::cast).toList();
        if (filters.size() != 1 || !filters.getFirst().usesAuthoritativeEntitlements()) {
            throw new IllegalStateException("Strict M2M guard is not installed in the runtime chain");
        }
    }

    @Bean
    @ConditionalOnMissingBean(
            SecurityFilterChain.class
    )
    SecurityFilterChain
    securityFilterChain(
            HttpSecurity http,
            ObjectProvider<OidcAuthenticationAdapter>
                    oidcAuthenticationAdapterProvider,
            SecurityContextRepository
                    securityContextRepository,
            CsrfTokenRepository
                    csrfTokenRepository,
            AuthenticationCapabilitiesProperties
                    capabilities,
            SecurityAuditPort
                    securityAuditPort,
            RestrictedLocalSessionFilter
                    restrictedLocalSessionFilter,
            ObjectProvider<TresorPaySubscriptionKeyFilter>
                    tresorPaySubscriptionKeyFilterProvider,
            ObjectProvider<M2mEntitlementAuthorizationUseCase> entitlementAuthorizationProvider,
            @Value("${sixpay.security.m2m.strict-entitlements-enabled:false}") boolean strictEntitlementsEnabled,
            @Value("${sixpay.security.m2m.enabled:false}") boolean m2mEnabled,
            @Value("${sixpay.security.m2m.issuer-uri:}") String m2mIssuer,
            @Value("${sixpay.security.m2m.jwk-set-uri:}") String m2mJwkSetUri,
            @Value("${sixpay.security.m2m.audience:}") String m2mAudience
    ) throws Exception {

        RequestMatcher bearerRequest =
                request -> {
                    String authorization =
                            request.getHeader(
                                    HttpHeaders.AUTHORIZATION
                            );

                    String path = request.getRequestURI().substring(request.getContextPath().length());
                    if (RevocationReconciliationHttpBoundary.matches(request)
                            || path.startsWith("/internal/api/v1/administration/m2m-entitlements/")) {
                        return false;
                    }
                    return authorization != null
                            && authorization
                            .startsWith(
                                    "Bearer "
                            );
                };

        AuditingAuthenticationEntryPoint
                auditingAuthenticationEntryPoint =
                new AuditingAuthenticationEntryPoint(
                        securityAuditPort
                );

        http
                .httpBasic(
                        AbstractHttpConfigurer::disable
                )
                .formLogin(
                        AbstractHttpConfigurer::disable
                )
                .exceptionHandling(
                        exceptions ->
                                exceptions
                                        .authenticationEntryPoint(
                                                auditingAuthenticationEntryPoint
                                        )
                )
                .securityContext(
                        context ->
                                context
                                        .securityContextRepository(
                                                securityContextRepository
                                        )
                )
                .sessionManagement(
                        session ->
                                session
                                        .sessionCreationPolicy(
                                                SessionCreationPolicy.IF_REQUIRED
                                        )
                )
                .csrf(
                        csrf -> {
                            csrf.csrfTokenRepository(
                                    csrfTokenRepository
                            );

                            /*
                             * SIXPAY is an Angular SPA. Angular sends the raw
                             * XSRF-TOKEN cookie value input X-XSRF-TOKEN.
                             *
                             * Spring Security's default XOR request handler
                             * expects a BREACH-encoded request token and
                             * therefore rejects the otherwise identical raw
                             * cookie/header pair as an invalid CSRF token.
                             *
                             * Use the plain request-attribute handler for the
                             * SPA contract while retaining CookieCsrfTokenRepository.
                             */
                            csrf.csrfTokenRequestHandler(
                                    new CsrfTokenRequestAttributeHandler()
                            );

                            csrf.ignoringRequestMatchers(
                                    bearerRequest
                            );

                            if (capabilities
                                    .localEnabled()) {
                                csrf.ignoringRequestMatchers(
                                        request ->
                                                HttpMethod.POST
                                                        .matches(
                                                                request.getMethod()
                                                        )
                                                        && "/api/v1/auth/login"
                                                        .equals(
                                                                request.getRequestURI()
                                                        )
                                );
                            }

                            if (capabilities
                                    .ldapEnabled()) {
                                csrf.ignoringRequestMatchers(
                                        request ->
                                                HttpMethod.POST
                                                        .matches(
                                                                request.getMethod()
                                                        )
                                                        && "/api/v1/auth/login/ldap"
                                                        .equals(
                                                                request.getRequestURI()
                                                        )
                                );
                            }
                        }
                )
                .authorizeHttpRequests(
                        authorize -> {
                            authorize
                                    .requestMatchers(
                                            "/actuator/health",
                                            "/actuator/health/**"
                                    )
                                    .permitAll();

                            /*
                             * Springdoc is disabled by default input bootstrap
                             * application.yml. When a development/sandbox
                             * profile explicitly enables it, its static UI
                             * resources and OpenAPI descriptor must remain
                             * reachable without an application session.
                             *
                             * This does not expose business APIs: the final
                             * anyRequest().authenticated() rule is preserved.
                             */
                            authorize
                                    .requestMatchers(
                                            "/swagger-ui.html",
                                            "/swagger-ui/**",
                                            "/v3/api-docs",
                                            "/v3/api-docs/**"
                                    )
                                    .permitAll();

                            if (capabilities
                                    .localEnabled()) {
                                authorize
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                "/api/v1/auth/login"
                                        )
                                        .permitAll();
                            }

                            if (capabilities
                                    .ldapEnabled()) {
                                authorize
                                        .requestMatchers(
                                                HttpMethod.POST,
                                                "/api/v1/auth/login/ldap"
                                        )
                                        .permitAll();
                            }

                            // When M2M is disabled, do not fall back to a human OIDC identity.
                            if (!m2mEnabled) {
                                authorize.requestMatchers(
                                        HttpMethod.POST, "/v1/payments/initiate"
                                ).denyAll();
                                authorize.requestMatchers(
                                        HttpMethod.GET, "/v1/payments/*/confirmation-challenge"
                                ).denyAll();
                                authorize.requestMatchers(
                                        HttpMethod.POST,
                                        "/v1/payments/*/confirmation-challenge/verify",
                                        "/v1/payments/*/confirmation-challenge/resend"
                                ).denyAll();
                            }
                            authorize
                                    .anyRequest()
                                    .authenticated();
                        }
                )
                /*
                 * ExceptionTranslationFilter must wrap the restricted-session
                 * filter so AccessDeniedException is translated consistently
                 * by Spring Security. AuthorizationFilter remains downstream.
                 */
                .addFilterAfter(
                        restrictedLocalSessionFilter,
                        ExceptionTranslationFilter.class
                );

        TresorPaySubscriptionKeyFilter tresorPaySubscriptionKeyFilter =
                tresorPaySubscriptionKeyFilterProvider.getIfAvailable();

        if (tresorPaySubscriptionKeyFilter != null) {
            http.addFilterBefore(
                    tresorPaySubscriptionKeyFilter,
                    BasicAuthenticationFilter.class
            );
        }

        if (m2mEnabled) {
            http.addFilterBefore(
                    createM2mFilter(M2mJwtAuthenticationFilter.decoder(
                            m2mIssuer, m2mJwkSetUri, m2mAudience),
                            strictEntitlementsEnabled, entitlementAuthorizationProvider),
                    BearerTokenAuthenticationFilter.class);
        }

        if (capabilities
                .oidcEnabled()) {
            // The human OIDC resource server must not reinterpret M2M Bearer
            // tokens as human identities. All other requests are unchanged.
            var userBearerResolver = new DefaultBearerTokenResolver();
            http.oauth2ResourceServer(
                    oauth2 ->
                            oauth2
                                    /*
                                     * Resource Server authentication failures
                                     * happen inside BearerTokenAuthenticationFilter
                                     * and use the resource-server entry point,
                                     * not only exceptionHandling().
                                     *
                                     * Explicitly route them through SIXPAY's
                                     * auditing entry point.
                                     */
                                    .authenticationEntryPoint(
                                            auditingAuthenticationEntryPoint
                                    )
                                    .bearerTokenResolver(request ->
                                            M2mJwtAuthenticationFilter
                                                    .isPartnerM2mRequest(request)
                                                    ? null : userBearerResolver.resolve(request))
                                    .jwt(
                                            jwt ->
                                                    jwt.jwtAuthenticationConverter(
                                                            oidcAuthenticationAdapterProvider
                                                                    .getObject()
                                                    )
                                    )
            );
        }

        http.addFilterBefore(new com.sixpay.security.authentication.RevocationReconciliationSessionFilter(
                new SpringSecuritySessionManager(securityContextRepository, csrfTokenRepository),
                csrfTokenRepository,
                http.getSharedObject(org.springframework.context.ApplicationContext.class).getEnvironment()),
                org.springframework.security.web.csrf.CsrfFilter.class);
        return http.build();
    }
}
