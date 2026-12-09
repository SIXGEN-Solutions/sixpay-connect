package com.sixpay.bootstrap.configuration;

import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase;
import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase.Command;
import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.Target;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.ProofException;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.Failure;
import com.sixpay.administration.application.port.output.M2mRevocationOperationalEvidencePort;
import com.sixpay.administration.application.service.M2mRevocationRecoveryCoordinationService;
import com.sixpay.administration.application.service.M2mRevocationAtomicFinalizationService;
import com.sixpay.administration.infrastructure.keycloak.KeycloakM2mAdminConfiguration;
import com.sixpay.bootstrap.integration.partner.PartnerM2mActivationWiringConfiguration;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;
import com.sixpay.security.application.port.input.PartnerM2mActivationAuditEvidenceQuery;
import com.sixpay.security.application.port.input.PartnerM2mRevocationAuditEvidenceQuery;
import com.sixpay.security.application.port.input.PartnerM2mRevocationReconciliationAuditUseCase;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.application.port.output.PartnerEligibilityPort;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

/** B7-14/B7-15: actual composition, isolated from databases and external IAM. */
class M2mRevocationSpringConfigurationTest {
    private static final String KEYCLOAK = "sixpay.administration.keycloak.enabled";
    private static final String MAINTENANCE = "sixpay.administration.m2m-recovery.maintenance-enabled";
    private static final Command COMMAND = new Command("b71-client", "B71_PARTNER", "b71-correlation",
            "REMOTE_IN_FLIGHT", 2, true);
    private static final Target TARGET = new Target("b71-client", "B71_PARTNER", "b71-correlation",
            UUID.randomUUID(), 3);

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PartnerM2mRevocationAuditEvidenceQuery evidence = mock(PartnerM2mRevocationAuditEvidenceQuery.class);
    private final PartnerM2mRevocationReconciliationAuditUseCase audit = mock(PartnerM2mRevocationReconciliationAuditUseCase.class);
    private final CurrentUserProvider users = mock(CurrentUserProvider.class);

    private ApplicationContextRunner runner() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("b71-admin", "b71-admin", Set.of("ROLE_ADMIN")));
        return new ApplicationContextRunner()
                .withUserConfiguration(KeycloakM2mAdminConfiguration.class, PartnerM2mActivationWiringConfiguration.class)
                .withPropertyValues("sixpay.administration.keycloak.base-url=http://127.0.0.1:1",
                        "sixpay.administration.keycloak.realm=local-realm",
                        "sixpay.administration.keycloak.admin-client-id=b71-provider-admin",
                        "sixpay.administration.keycloak.admin-client-secret=synthetic-b71-test-secret",
                        "sixpay.administration.m2m-entitlements.enabled=false",
                        "sixpay.administration.m2m-rotation.enabled=false")
                .withBean(JdbcTemplate.class, () -> jdbc)
                .withBean(CurrentUserProvider.class, () -> users)
                .withBean(PartnerM2mRevocationAuditEvidenceQuery.class, () -> evidence)
                .withBean(PartnerM2mRevocationReconciliationAuditUseCase.class, () -> audit)
                .withBean(PartnerMachineIdentityManagementUseCase.class, () -> mock(PartnerMachineIdentityManagementUseCase.class))
                .withBean(PartnerEligibilityPort.class, () -> mock(PartnerEligibilityPort.class))
                .withBean(M2mEntitlementManagementUseCase.class, () -> mock(M2mEntitlementManagementUseCase.class))
                .withBean(PartnerM2mActivationAuditEvidenceQuery.class, () -> mock(PartnerM2mActivationAuditEvidenceQuery.class));
    }

    private ApplicationContextRunner enabled() {
        return runner().withPropertyValues(KEYCLOAK + "=true", MAINTENANCE + "=true");
    }

    private void noPersistence() {
        // Allow the expected Spring bean lifecycle initialization.
        verify(jdbc, times(1)).afterPropertiesSet();

        // No persistence or Security audit interaction is allowed.
        verifyNoMoreInteractions(jdbc);
        verifyNoInteractions(evidence, audit);
    }

    private void assertAbsent(org.springframework.context.ApplicationContext context) {
        assertThat(context.getBeansOfType(PartnerM2mRevocationReconciliationUseCase.class)).isEmpty();
        assertThat(context.getBeansOfType(M2mRevocationRecoveryCoordinationService.class)).isEmpty();
        assertThat(context.getBeansOfType(M2mRevocationAtomicFinalizationService.class)).isEmpty();
        noPersistence();
    }

    private void assertRefused(org.springframework.context.ApplicationContext context) {
        assertThat(context.getBeansOfType(PartnerM2mRevocationReconciliationUseCase.class)).hasSize(1);
        var useCase = context.getBean(PartnerM2mRevocationReconciliationUseCase.class);
        var ex = assertThrows(IllegalStateException.class, () -> useCase.reconcile(COMMAND));
        assertThat(ex.getMessage()).isEqualTo("Independent operational evidence unavailable");
        noPersistence();
    }

    private void assertIamRefused(org.springframework.context.ApplicationContext context) {
        var provider = context.getBean(KeycloakM2mRevocationConfinementPort.class);
        var ex = assertThrows(ProofException.class, () -> provider.prove(TARGET));
        assertThat(ex.failure()).isEqualTo(Failure.INDEPENDENT_EVIDENCE_UNAVAILABLE);
    }

    @Test void keycloakDisabledEvenWhenMaintenanceEnabled() {
        runner().withPropertyValues(KEYCLOAK + "=false", MAINTENANCE + "=true").run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            assertAbsent(context);
            assertThat(context.getBeansOfType(KeycloakM2mRevocationConfinementPort.class)).isEmpty();
        });
    }

    @Test void keycloakMissingEvenWhenMaintenanceEnabled() {
        runner().withPropertyValues(MAINTENANCE + "=true").run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            assertAbsent(context);
        });
    }

    @Test void maintenanceDisabledWithKeycloakEnabled() {
        runner().withPropertyValues(KEYCLOAK + "=true", MAINTENANCE + "=false").run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            assertAbsent(context);
            assertThat(context.getBeansOfType(KeycloakM2mRevocationConfinementPort.class)).hasSize(1);
        });
    }

    @Test void maintenanceMissingWithKeycloakEnabled() {
        runner().withPropertyValues(KEYCLOAK + "=true").run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            assertAbsent(context);
        });
    }

    @Test void noOperationalSourceRefusesBeforeTx1() {
        var iam = mock(IndependentKeycloakVisibilityPort.class);
        enabled().withBean(IndependentKeycloakVisibilityPort.class, () -> iam).run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            assertRefused(context);
            verifyNoInteractions(iam);
        });
    }

    @Test void ambiguousOperationalSourcesRefuseBeforeTx1() {
        var first = mock(M2mRevocationOperationalEvidencePort.class);
        var second = mock(M2mRevocationOperationalEvidencePort.class);
        var iam = mock(IndependentKeycloakVisibilityPort.class);
        enabled().withBean("firstOperational", M2mRevocationOperationalEvidencePort.class, () -> first)
                .withBean("secondOperational", M2mRevocationOperationalEvidencePort.class, () -> second)
                .withBean(IndependentKeycloakVisibilityPort.class, () -> iam).run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    assertRefused(context);
                    verifyNoInteractions(first, second, iam);
                });
    }

    @Test void noIamSourceRefusesBeforeTx1AndProviderRead() {
        var operational = mock(M2mRevocationOperationalEvidencePort.class);
        enabled().withBean(M2mRevocationOperationalEvidencePort.class, () -> operational).run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            assertRefused(context);
            assertIamRefused(context);
            verifyNoInteractions(operational);
        });
    }

    @Test void ambiguousIamSourcesRefuseBeforeTx1AndProviderRead() {
        var operational = mock(M2mRevocationOperationalEvidencePort.class);
        var first = mock(IndependentKeycloakVisibilityPort.class);
        var second = mock(IndependentKeycloakVisibilityPort.class);
        enabled().withBean(M2mRevocationOperationalEvidencePort.class, () -> operational)
                .withBean("firstIam", IndependentKeycloakVisibilityPort.class, () -> first)
                .withBean("secondIam", IndependentKeycloakVisibilityPort.class, () -> second).run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    assertRefused(context);
                    assertIamRefused(context);
                    verifyNoInteractions(operational, first, second);
                });
    }

    @Test void uniqueSourcesAreSelectedButNotTreatedAsProof() {
        var operational = mock(M2mRevocationOperationalEvidencePort.class);
        var iam = mock(IndependentKeycloakVisibilityPort.class);
        when(operational.acquire(COMMAND, "b71-admin")).thenReturn(Optional.empty());
        when(iam.verify(any())).thenReturn(Optional.empty());
        enabled().withBean(M2mRevocationOperationalEvidencePort.class, () -> operational)
                .withBean(IndependentKeycloakVisibilityPort.class, () -> iam).run(context -> {
                    assertThat(context.getStartupFailure()).isNull();
                    assertThat(context.getBeansOfType(M2mRevocationRecoveryCoordinationService.class)).hasSize(1);
                    assertThat(context.getBeansOfType(M2mRevocationAtomicFinalizationService.class)).hasSize(1);
                    assertRefused(context);
                    verify(operational).acquire(COMMAND, "b71-admin");
                    verifyNoInteractions(iam);
                    assertIamRefused(context);
                    verify(iam).verify(argThat(check -> TARGET.equals(check.target())));
                    noPersistence();
                });
    }

    @Test void bothSourcesMissingRefuseBeforeTx1() {
        enabled().run(context -> {
            assertThat(context.getStartupFailure()).isNull();
            assertRefused(context);
            assertIamRefused(context);
        });
    }
}
