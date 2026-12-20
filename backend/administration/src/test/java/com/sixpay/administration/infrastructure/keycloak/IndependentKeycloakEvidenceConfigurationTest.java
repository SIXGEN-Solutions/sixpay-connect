package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort;
import com.sixpay.administration.infrastructure.keycloak.IndependentKeycloakCorroborationAdapter.TrustSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class IndependentKeycloakEvidenceConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(IndependentKeycloakEvidenceConfiguration.class);
    @Test void disabledByDefault() {
        runner.run(c -> assertThat(c.getBeansOfType(IndependentKeycloakVisibilityPort.class)).isEmpty());
    }
    @Test void maintenanceWithoutTrustDoesNotRegisterSource() {
        runner.withPropertyValues("sixpay.administration.keycloak.enabled=true",
                "sixpay.administration.m2m-recovery.maintenance-enabled=true")
                .run(c -> assertThat(c.getBeansOfType(IndependentKeycloakVisibilityPort.class)).isEmpty());
    }
    @Test void trustWithoutMaintenanceDoesNotRegisterSource() {
        runner.withPropertyValues("sixpay.administration.keycloak.enabled=true")
                .withBean(TrustSource.class, () -> mock(TrustSource.class))
                .run(c -> assertThat(c.getBeansOfType(IndependentKeycloakVisibilityPort.class)).isEmpty());
    }
    @Test void missingCredentialsWithTrustFailsClosed() {
        runner.withPropertyValues("sixpay.administration.keycloak.enabled=true",
                "sixpay.administration.m2m-recovery.maintenance-enabled=true")
                .withBean(TrustSource.class, () -> mock(TrustSource.class))
                .run(c -> assertThat(c.getStartupFailure()).isNotNull());
    }
    @Test void multipleTrustSourcesFailClosed() {
        runner.withPropertyValues("sixpay.administration.keycloak.enabled=true",
                "sixpay.administration.m2m-recovery.maintenance-enabled=true")
                .withBean("firstTrust", TrustSource.class, () -> mock(TrustSource.class))
                .withBean("secondTrust", TrustSource.class, () -> mock(TrustSource.class))
                .run(c -> assertThat(c.getStartupFailure()).isNotNull());
    }
}
