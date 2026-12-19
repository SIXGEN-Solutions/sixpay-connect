package com.sixpay.bootstrap.integration.persistence;

import com.sixpay.SixpayApplication;
import com.sixpay.security.application.exception.PartnerMachineIdentityConflictException;
import com.sixpay.security.application.exception.PartnerMachineIdentityPartnerNotActiveException;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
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
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** Real PostgreSQL / Flyway proof of the Security M2M management use case.
 * No HTTP or Keycloak provisioning is exercised.
 */
@SpringBootTest(
        classes = SixpayApplication.class,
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
                // Persistence test: no live Keycloak administrative integration.
                "sixpay.administration.keycloak.enabled=false",
                "sixpay.payment.callback.enabled=false",
                "sixpay.customer.verification.banking.enabled=false",
                "sixpay.notification.operational.email.enabled=false",
                "sixpay.notification.operational.retry.enabled=false",
                "sixpay.notification.operational.operations.retention-enabled=false",
                "sixpay.notification.operational.operations.metrics-enabled=false",
                "sixpay.accounting.batch.cutoff-zone=Africa/Douala",
                "sixpay.accounting.batch.cutoff-time=23:59"
        }
)
@ActiveProfiles("standalone")
@Testcontainers(disabledWithoutDocker = true)
class PartnerMachineIdentityHardeningIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("sixpay_m2m_hardening")
            .withUsername("sixpay")
            .withPassword("sixpay-test");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + "?currentSchema=sixpay");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.hikari.schema", () -> "sixpay");
    }

    @Autowired PartnerMachineIdentityManagementUseCase management;
    @Autowired JdbcTemplate jdbc;

    @MockitoBean CurrentUserProvider users;
    @MockitoBean PartnerEligibilityPort eligibility;

    @BeforeEach
    void mockAdministrativeBoundary() {
        when(users.requireCurrentUser()).thenReturn(
                new AuthenticatedUser("m2m-it-admin", "m2m-it-admin", Set.of("ROLE_ADMIN")));
        when(eligibility.isActivePartner("M2M_IT_ACTIVE")).thenReturn(true);
        when(eligibility.isActivePartner("M2M_IT_INACTIVE")).thenReturn(false);
    }

    @Test
    void flyway701IsAppliedWithoutRewritingBaseline() {
        Integer version701 = jdbc.queryForObject(
                "select count(*) from sixpay.flyway_schema_history where version = '701' and success = true",
                Integer.class);
        assertThat(version701).isEqualTo(1);
        Integer columns = jdbc.queryForObject(
                "select count(*) from information_schema.columns "
                        + "where table_schema = 'sixpay' and table_name = 'security_audit_events' "
                        + "and column_name in ('machine_subject','partner_identifier','correlation_id','outcome')",
                Integer.class);
        assertThat(columns).isEqualTo(4);
    }

    @Test
    void createsDisabledAndIdempotentLinkWithExactlyOneAudit() {
        String subject = "it-create-" + UUID.randomUUID();
        String correlation = "corr-" + UUID.randomUUID();
        var first = management.createDisabled(" " + subject + " ", "M2M_IT_ACTIVE", correlation);
        var again = management.createDisabled(subject, "M2M_IT_ACTIVE", correlation);
        assertThat(first.id()).isEqualTo(again.id());
        assertThat(first.enabled()).isFalse();
        assertThat(countLinks(subject)).isEqualTo(1);
        assertThat(countAudits(subject, "M2M_LINK_CREATED")).isEqualTo(1);
    }

    @Test
    void conflictDoesNotReassignAndWritesDurableRejectionAudit() {
        String subject = "it-conflict-" + UUID.randomUUID();
        management.createDisabled(subject, "M2M_IT_ACTIVE", "corr-create");
        assertThatThrownBy(() -> management.createDisabled(subject, "OTHER_PARTNER", "corr-conflict"))
                .isInstanceOf(PartnerMachineIdentityConflictException.class);
        assertThat(jdbc.queryForObject(
                "select partner_identifier from sixpay.security_partner_machine_identities where machine_subject = ?",
                String.class, subject)).isEqualTo("M2M_IT_ACTIVE");
        assertThat(countLinks(subject)).isEqualTo(1);
        assertThat(countAudits(subject, "M2M_LINK_REJECTED")).isEqualTo(1);
    }

    @Test
    void inactivePartnerCannotBeLinkedAndRefusalIsPersisted() {
        String subject = "it-inactive-" + UUID.randomUUID();
        assertThatThrownBy(() -> management.createDisabled(subject, "M2M_IT_INACTIVE", "corr-inactive"))
                .isInstanceOf(PartnerMachineIdentityPartnerNotActiveException.class);
        assertThat(countLinks(subject)).isZero();
        assertThat(countAudits(subject, "M2M_LINK_REJECTED")).isEqualTo(1);
    }

    @Test
    void disableIsIdempotentAndDoesNotCreateAuditForNoop() {
        String subject = "it-disable-" + UUID.randomUUID();
        management.createDisabled(subject, "M2M_IT_ACTIVE", "corr-create");
        management.disable(subject, "corr-disable");
        management.disable(subject, "corr-disable-again");
        assertThat(countLinks(subject)).isEqualTo(1);
        assertThat(countAudits(subject, "M2M_LINK_DISABLED")).isZero();
        assertThat(management.findAdministrative(subject).orElseThrow().enabled()).isFalse();
    }

    @Test
    void concurrentSamePartnerCreatesOneAssociation() throws Exception {
        String subject = "it-race-" + UUID.randomUUID();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        Callable<UUID> action = () -> {
            ready.countDown();
            if (!go.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
            return management.createDisabled(subject, "M2M_IT_ACTIVE", "corr-race").id();
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(action);
            var second = executor.submit(action);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(second.get(30, TimeUnit.SECONDS));
        } finally {
            go.countDown();
        }
        assertThat(countLinks(subject)).isEqualTo(1);
        assertThat(countAudits(subject, "M2M_LINK_CREATED")).isEqualTo(1);
    }

    @Test
    void operationalAuditRejectsUpdateAndDelete() {
        String subject = "it-audit-" + UUID.randomUUID();
        management.createDisabled(subject, "M2M_IT_ACTIVE", "corr-immutable");
        String id = jdbc.queryForObject(
                "select id::text from sixpay.security_audit_events "
                        + "where machine_subject = ? and event_type = 'M2M_LINK_CREATED'",
                String.class, subject);
        assertThrows(org.springframework.dao.DataAccessException.class,
                () -> jdbc.update("update sixpay.security_audit_events set outcome = 'OTHER' where id = ?::uuid", id));
        assertThrows(org.springframework.dao.DataAccessException.class,
                () -> jdbc.update("delete from sixpay.security_audit_events where id = ?::uuid", id));
        assertThat(countAudits(subject, "M2M_LINK_CREATED")).isEqualTo(1);
    }

    private int countLinks(String subject) {
        return jdbc.queryForObject(
                "select count(*) from sixpay.security_partner_machine_identities where machine_subject = ?",
                Integer.class, subject);
    }

    private int countAudits(String subject, String type) {
        return jdbc.queryForObject(
                "select count(*) from sixpay.security_audit_events where machine_subject = ? and event_type = ?",
                Integer.class, subject, type);
    }
}
