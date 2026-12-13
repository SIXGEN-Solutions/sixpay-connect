package com.sixpay.bootstrap.integration.persistence;

import com.sixpay.SixpayApplication;
import com.sixpay.administration.infrastructure.keycloak.KeycloakM2mClientAdministrationAdapter;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort;
import com.sixpay.administration.application.port.output.M2mActivationOperationPort;
import com.sixpay.administration.application.port.input.PartnerM2mActivationUseCase;
import com.sixpay.administration.application.model.KeycloakM2mClientView;
import com.sixpay.administration.infrastructure.keycloak.KeycloakM2mAdminException;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.application.port.input.PartnerMachineIdentityQueryUseCase;
import com.sixpay.security.application.port.input.PartnerM2mActivationAuditEvidenceQuery;
import com.sixpay.security.application.port.output.PartnerEligibilityPort;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

/**
 * PROV-4B.2: real PostgreSQL + Flyway + Spring transactions, but mocked Keycloak.
 * No real Keycloak, gateway, mTLS or JWT proof is claimed by this class.
 */
@SpringBootTest(classes = SixpayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
            "spring.jpa.hibernate.ddl-auto=validate",
            "spring.jpa.properties.hibernate.default_schema=sixpay",
            "spring.flyway.enabled=true",
            "spring.flyway.schemas=sixpay",
            "spring.flyway.default-schema=sixpay",
            "spring.flyway.create-schemas=true",
            "spring.flyway.locations=classpath:db/migration",
            "spring.flyway.validate-on-migrate=true",
            "spring.flyway.baseline-on-migrate=false",
            "spring.flyway.clean-disabled=true",
            "spring.flyway.out-of-order=true",
            "sixpay.administration.keycloak.enabled=true",
            "sixpay.payment.callback.enabled=false",
            "sixpay.customer.verification.banking.enabled=false",
            "sixpay.notification.operational.email.enabled=false",
            "sixpay.notification.operational.retry.enabled=false",
            "sixpay.notification.operational.operations.retention-enabled=false",
            "sixpay.notification.operational.operations.metrics-enabled=false",
            "sixpay.accounting.batch.cutoff-zone=Africa/Douala",
            "sixpay.accounting.batch.cutoff-time=23:59"
        })
@ActiveProfiles("standalone")
@Testcontainers(disabledWithoutDocker = true)
class PartnerM2mActivationPostgreSqlIT {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("sixpay_prov4b2")
            .withUsername("sixpay")
            .withPassword("sixpay-test");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + "?currentSchema=sixpay");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.hikari.schema", () -> "sixpay");
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired M2mActivationOperationPort operations;
    @Autowired PartnerM2mActivationUseCase activation;
    @Autowired PartnerMachineIdentityManagementUseCase identities;
    @Autowired PartnerMachineIdentityQueryUseCase query;
    @Autowired PartnerM2mActivationAuditEvidenceQuery auditEvidence;
    @MockitoBean CurrentUserProvider users;
    @MockitoBean PartnerEligibilityPort eligibility;
    @MockitoBean(enforceOverride = true) KeycloakM2mClientAdministrationAdapter keycloak;
    // The real factory calls a method on the concrete adapter; do not invoke it on a mock.
    @MockitoBean(name = "keycloakM2mRevocationConfinementPort", enforceOverride = true)
    KeycloakM2mRevocationConfinementPort confinement;

    @BeforeEach void admin() {
        when(users.requireCurrentUser()).thenReturn(
                new AuthenticatedUser("it-admin", "it-admin", Set.of("ROLE_ADMIN")));
        when(eligibility.isActivePartner("IT_PARTNER")).thenReturn(true);
    }

    private String unique() { return "it-" + UUID.randomUUID(); }
    private int auditCount(String subject, String type) {
        return jdbc.queryForObject("select count(*) from sixpay.security_audit_events "
                + "where machine_subject=? and event_type=?", Integer.class, subject, type);
    }

    @Test void flywayMigrationsAndStatusConstraintExist() {
        for (String version : new String[]{"702", "803", "804", "805"}) {
            assertThat(jdbc.queryForObject("select count(*) from sixpay.flyway_schema_history "
                    + "where version=? and success=true", Integer.class, version)).isEqualTo(1);
        }
        String client = unique();
        assertThat(operations.reserve(client, "IT_PARTNER", unique(), "it-admin")).isTrue();
        assertThat(operations.load(client).status()).isEqualTo("STARTED");
    }

    @Test void twoConcurrentClaimsYieldOneWinnerOnRealPostgres() throws Exception {
        String client = unique(), corr = unique();
        assertThat(operations.reserve(client, "IT_PARTNER", corr, "it-admin")).isTrue();
        CountDownLatch ready = new CountDownLatch(2), start = new CountDownLatch(1);
        AtomicInteger claimed = new AtomicInteger(), rejected = new AtomicInteger();
        Runnable attempt = () -> {
            ready.countDown();
            try {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("barrier");
                operations.transition(client, corr, "STARTED", "REMOTE_IN_FLIGHT");
                claimed.incrementAndGet();
            } catch (IllegalStateException error) {
                rejected.incrementAndGet();
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(error);
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(attempt);
            var b = pool.submit(attempt);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            a.get(30, TimeUnit.SECONDS);
            b.get(30, TimeUnit.SECONDS);
        } finally {
            start.countDown();
        }
        assertThat(claimed.get()).isEqualTo(1);
        assertThat(rejected.get()).isEqualTo(1);
        assertThat(operations.load(client).status()).isEqualTo("REMOTE_IN_FLIGHT");
    }

    @Test void correlationConflictCannotOverwriteExistingOperation() {
        String client = unique(), first = unique();
        assertThat(operations.reserve(client, "IT_PARTNER", first, "it-admin")).isTrue();
        assertThat(operations.reserve(client, "IT_PARTNER", unique(), "it-admin")).isFalse();
        assertThat(operations.load(client).correlationId()).isEqualTo(first);
    }

    @Test void realSecurityActivationAuditAndDisabledResolution() {
        String subject = unique();
        identities.createDisabled(subject, "IT_PARTNER", unique());
        assertThat(query.findByMachineSubject(subject)).isEmpty();
        identities.enable(subject, "IT_PARTNER", unique());
        assertThat(query.findByMachineSubject(subject)).isPresent();
        assertThat(auditCount(subject, "M2M_LINK_ENABLED")).isEqualTo(1);
        identities.disable(subject, unique());
        // This proves enabled-only resolution, NOT an end-to-end HTTP/JWT rejection.
        assertThat(query.findByMachineSubject(subject)).isEmpty();
        assertThat(auditCount(subject, "M2M_LINK_DISABLED")).isEqualTo(1);
    }

    @Test void recoveryClaimIsPersistedAndOneTimeOnPostgres() {
        String client = unique(), corr = unique();
        assertThat(operations.reserve(client, "IT_PARTNER", corr, "it-admin")).isTrue();
        operations.transition(client, corr, "STARTED", "REMOTE_IN_FLIGHT");
        assertThat(operations.claimRecovery(client, "IT_PARTNER", corr,
                "REMOTE_IN_FLIGHT", "recovery-admin")).isTrue();
        assertThat(operations.claimRecovery(client, "IT_PARTNER", corr,
                "REMOTE_IN_FLIGHT", "second-admin")).isFalse();
        assertThat(operations.load(client).status()).isEqualTo("RECOVERY_IN_FLIGHT");
        assertThat(jdbc.queryForObject("select recovery_actor_subject "
                + "from sixpay.administration_m2m_activation_operations where client_id=?",
                String.class, client)).isEqualTo("recovery-admin");
    }

    @Test void committedSecurityAuditIsBoundToCorrelationAndInvalidatedByDisable() {
        String client = unique(), corr = unique();
        identities.createDisabled(client, "IT_PARTNER", unique());
        identities.enable(client, "IT_PARTNER", corr);
        assertThat(auditEvidence.hasCommittedEnable(client, "IT_PARTNER", corr, "it-admin")).isTrue();
        assertThat(auditEvidence.hasCommittedEnable(client, "IT_PARTNER", "wrong", "it-admin")).isFalse();
        identities.disable(client, unique());
        assertThat(auditEvidence.hasCommittedEnable(client, "IT_PARTNER", corr, "it-admin")).isFalse();
    }

    @Test void unknownProviderOutcomeIsDurableAndDoesNotEnableSecurity() {
        String subject = unique(), corr = unique();
        identities.createDisabled(subject, "IT_PARTNER", unique());
        when(keycloak.findExact(subject)).thenReturn(
                java.util.Optional.of(new KeycloakM2mClientView(subject, false)));
        when(keycloak.isProjectionCompliant(subject, false, Set.of())).thenReturn(true);
        when(keycloak.enable(subject, Set.of())).thenThrow(
                new KeycloakM2mAdminException(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME));
        assertThrows(KeycloakM2mAdminException.class,
                () -> activation.activate(subject, "IT_PARTNER", corr));
        assertThat(operations.load(subject).status()).isEqualTo("UNKNOWN");
        assertThat(query.findByMachineSubject(subject)).isEmpty();
        verify(keycloak, times(1)).enable(subject, Set.of());
        assertThrows(IllegalStateException.class,
                () -> activation.activate(subject, "IT_PARTNER", corr));
        verify(keycloak, times(1)).enable(subject, Set.of()); // No blind remote retry.
    }
}
