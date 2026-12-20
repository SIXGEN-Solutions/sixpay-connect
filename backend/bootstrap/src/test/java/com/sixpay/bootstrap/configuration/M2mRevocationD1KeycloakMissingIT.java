package com.sixpay.bootstrap.configuration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.PropertySource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNull;

@SpringBootTest(
        classes = {
                M2mRevocationReconciliationHttpIT.TestApplication.class
        },
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.config.location=optional:classpath:/v303d1-isolated.yml",
                "sixpay.security.authentication.local.enabled=false",
                "sixpay.security.authentication.oidc.enabled=true",
                "sixpay.security.authentication.ldap.enabled=false",
                "sixpay.security.m2m.strict-entitlements-enabled=false",
                "sixpay.security.m2m.enabled=false",
                "sixpay.administration.m2m-recovery.maintenance-enabled=true"
        }
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(
        initializers = M2mRevocationD1KeycloakMissingIT
                .MissingKeycloakPropertyInitializer.class
)
class M2mRevocationD1KeycloakMissingIT
        extends M2mRevocationD1Support {

    @Test
    void unavailableRouteCannotReachUseCase() throws Exception {
        assertNull(environment.getProperty(KEYCLOAK));
        assertDisabled();
    }

    static class MissingKeycloakPropertyInitializer
            implements ApplicationContextInitializer<
            ConfigurableApplicationContext> {

        @Override
        public void initialize(
                ConfigurableApplicationContext context
        ) {
            var sources = context.getEnvironment()
                    .getPropertySources();

            List<PropertySource<?>> originals =
                    new ArrayList<>();

            sources.forEach(originals::add);

            for (PropertySource<?> original : originals) {
                if ("configurationProperties".equals(original.getName())) {
                    continue;
                }

                if (original.getProperty(KEYCLOAK) != null) {
                    sources.replace(
                            original.getName(),
                            new PropertySource<PropertySource<?>>(
                                    original.getName(),
                                    original
                            ) {
                                @Override
                                public Object getProperty(String name) {
                                    return KEYCLOAK.equals(name)
                                            ? null
                                            : source.getProperty(name);
                                }
                            }
                    );
                }
            }
        }
    }
}