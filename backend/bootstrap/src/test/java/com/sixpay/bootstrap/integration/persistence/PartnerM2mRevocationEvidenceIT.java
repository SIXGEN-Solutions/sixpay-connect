package com.sixpay.bootstrap.integration.persistence;

import com.sixpay.SixpayApplication;
import com.sixpay.security.application.port.input.PartnerM2mRevocationAuditEvidenceQuery;
import com.sixpay.security.application.port.input.PartnerM2mRevocationReconciliationAuditUseCase;
import com.sixpay.security.application.port.input.PartnerM2mRevocationReconciliationAuditUseCase.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.Instant;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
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
                "sixpay.administration.keycloak.enabled=false",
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
                "sixpay.payment.callback.enabled=false",
                "sixpay.messaging.outbox.enabled=false",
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
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class PartnerM2mRevocationEvidenceIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("sixpay_revocation_evidence")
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

    @Autowired PartnerM2mRevocationAuditEvidenceQuery evidence;
    @Autowired PartnerM2mRevocationReconciliationAuditUseCase audit;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired M2mEntitlementManagementUseCase entitlements;
    @PersistenceContext EntityManager entityManager;
    private static final String PARTNER = "M2M_IT_ACTIVE";
    private static final String ORIGINAL = "m2m-it-admin";

    private String revoked() {
        String client = "it-reconcile-" + UUID.randomUUID();
        management.createDisabled(client, PARTNER, "create");
        management.enable(client, PARTNER, "enable");
        management.emergencyRevoke(client, PARTNER, "revoke");
        return client;
    }
    private Evidence proof(Confinement outcome) {
        return new Evidence("local-realm", Instant.now().minusSeconds(1), UUID.randomUUID(), UUID.randomUUID(), 3, outcome);
    }
    private int count(String client) {
        return jdbc.queryForObject("select count(*) from security_audit_events where machine_subject=? and event_type='M2M_REVOCATION_RECONCILED'", Integer.class, client);
    }
    @Test void migrationAndExactHistoricalEvidence() {
        assertThat(jdbc.queryForObject("select count(*) from sixpay.flyway_schema_history where version='705' and success=true", Integer.class)).isEqualTo(1);
        String client = revoked();
        assertThat(evidence.hasCommittedRevocation(client, PARTNER, "revoke", ORIGINAL)).isTrue();
        assertThat(evidence.hasCommittedRevocation(client, "OTHER", "revoke", ORIGINAL)).isFalse();
        assertThat(evidence.hasCommittedRevocation(client, PARTNER, "wrong", ORIGINAL)).isFalse();
        assertThat(evidence.hasCommittedRevocation(client, PARTNER, "revoke", "other")).isFalse();
        assertThat(evidence.hasCommittedRevocation("missing", PARTNER, "revoke", ORIGINAL)).isFalse();
        String disabled = "it-disabled-" + UUID.randomUUID();
        management.createDisabled(disabled, PARTNER, "create");
        assertThat(evidence.hasCommittedRevocation(disabled, PARTNER, "create", ORIGINAL)).isFalse();
    }
    @Test void contradictoryLaterEnableAuditFailsClosed() {
        String client = revoked();
        jdbc.update("insert into security_audit_events(id,event_type,actor_subject,provider,occurred_at,machine_subject,partner_identifier,correlation_id,outcome) values (?,'M2M_LINK_ENABLED',?,'SIXPAY',(select max(occurred_at)+interval '1 second' from security_audit_events where machine_subject=? and event_type='M2M_LINK_DISABLED' and outcome='REVOKED'),?,?,?,'ENABLED')", UUID.randomUUID(), ORIGINAL, client, client, PARTNER, "contradiction");
        assertThat(evidence.hasCommittedRevocation(client, PARTNER, "revoke", ORIGINAL)).isFalse();
    }
    @Test void duplicateHistoricalAuditFailsClosed() {
        String client = revoked();
        jdbc.update("insert into security_audit_events(id,event_type,actor_subject,provider,occurred_at,machine_subject,partner_identifier,correlation_id,outcome) values (?,'M2M_LINK_DISABLED',?,'SIXPAY',now()+interval '1 second',?,?,?,'REVOKED')", UUID.randomUUID(), ORIGINAL, client, PARTNER, "revoke");
        assertThat(evidence.hasCommittedRevocation(client, PARTNER, "revoke", ORIGINAL)).isFalse();
    }
    @Test void unfinishedEntitlementBlocksProof() {
        String client = "it-entitlement-revoke-" + UUID.randomUUID();
        management.createDisabled(client, PARTNER, "create");
        management.enable(client, PARTNER, "enable");
        entitlements.reserve(client, new M2mEntitlementManagementUseCase.ReplaceCommand(PARTNER,
                List.of("payment.read"), 0, "pending", "Synthetic test"));
        management.emergencyRevoke(client, PARTNER, "revoke");
        assertThat(evidence.hasCommittedRevocation(client, PARTNER, "revoke", ORIGINAL)).isFalse();
    }
    @Test void bothOutcomesCommitAndOriginalActorIsPreserved() {
        for (var outcome : Confinement.values()) {
            when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser(ORIGINAL, ORIGINAL, Set.of("ROLE_ADMIN")));
            String client = revoked();
            when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("recovery-admin", "recovery-admin", Set.of("ROLE_ADMIN")));
            new TransactionTemplate(transactionManager).executeWithoutResult(tx -> audit.record(client, PARTNER, "revoke", ORIGINAL, proof(outcome)));
            assertThat(count(client)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select outcome from security_audit_events where machine_subject=? and event_type='M2M_REVOCATION_RECONCILED'", String.class, client)).isEqualTo(outcome.name());
            assertThat(jdbc.queryForObject("select actor_subject from security_audit_events where machine_subject=? and event_type='M2M_REVOCATION_RECONCILED'", String.class, client)).isEqualTo("recovery-admin");
            assertThat(jdbc.queryForObject("select actor_subject from security_audit_events where machine_subject=? and outcome='REVOKED'", String.class, client)).isEqualTo(ORIGINAL);
            assertThat(management.isEmergencyRevoked(client)).isTrue();
            assertThat(management.findAdministrative(client).orElseThrow().enabled()).isFalse();
            assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("delete from security_audit_events where machine_subject=? and event_type='M2M_REVOCATION_RECONCILED'", client));
            assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("update security_audit_events set outcome='ABSENT' where machine_subject=? and event_type='M2M_REVOCATION_RECONCILED'", client));
            assertThat(count(client)).isEqualTo(1);
            assertThat(evidence.hasCommittedRevocation(client, PARTNER, "revoke", ORIGINAL)).isFalse();
            assertThrows(IllegalStateException.class, () -> new TransactionTemplate(transactionManager).executeWithoutResult(tx -> audit.record(client, PARTNER, "revoke", ORIGINAL, proof(outcome))));
            assertThat(count(client)).isEqualTo(1);
        }
    }
    @Test void rollbackAndNoTransactionRefuseAudit() {
        String client = revoked();
        var p = proof(Confinement.ABSENT);
        assertThrows(org.springframework.transaction.IllegalTransactionStateException.class, () -> audit.record(client, PARTNER, "revoke", ORIGINAL, p));
        TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        assertThrows(IllegalStateException.class, () -> readOnly.executeWithoutResult(tx -> audit.record(client, PARTNER, "revoke", ORIGINAL, p)));
        var invalid = new Evidence("local-realm", Instant.now(), UUID.randomUUID(), UUID.randomUUID(), -1, Confinement.ABSENT);
        assertThrows(IllegalArgumentException.class, () -> new TransactionTemplate(transactionManager).executeWithoutResult(tx -> audit.record(client, PARTNER, "revoke", ORIGINAL, invalid)));
        UUID marker = UUID.randomUUID();
        var failure = assertThrows(IllegalStateException.class, () -> new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            jdbc.update("insert into security_audit_events(id,event_type,occurred_at) values (?,'LOGIN_SUCCESS',now())", marker);
            audit.record(client, PARTNER, "revoke", ORIGINAL, p);
            // Force the JPA insert before failure; JDBC must see it in the same transaction.
            entityManager.flush();
            assertThat(count(client)).isEqualTo(1);
            throw new IllegalStateException("synthetic finalization failure");
        }));
        assertThat(failure.getMessage()).isEqualTo("synthetic finalization failure");
        assertThat(count(client)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from security_audit_events where id=?", Integer.class, marker)).isZero();
        assertThat(evidence.hasCommittedRevocation(client, PARTNER, "revoke", ORIGINAL)).isTrue();
    }
    @Test void invalidAuditOutcomeRejectedByDatabase() {
        String client = revoked();
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("insert into security_audit_events(id,event_type,actor_subject,provider,detail,occurred_at,machine_subject,partner_identifier,correlation_id,outcome) values (?,'M2M_REVOCATION_RECONCILED',?,'KEYCLOAK','test',now(),?,?,?,'UNKNOWN')", UUID.randomUUID(), ORIGINAL, client, PARTNER, "revoke"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("insert into security_audit_events(id,event_type,actor_subject,provider,detail,occurred_at,machine_subject,partner_identifier,correlation_id,outcome) values (?,'M2M_REVOCATION_RECONCILED',?,'KEYCLOAK','test',now(),?,?,?,null)", UUID.randomUUID(), ORIGINAL, client, PARTNER, "revoke"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("insert into security_audit_events(id,event_type,actor_subject,provider,detail,occurred_at,machine_subject,partner_identifier,correlation_id,outcome) values (?,'M2M_REVOCATION_RECONCILED',null,'KEYCLOAK','test',now(),?,?,?,'ABSENT')", UUID.randomUUID(), client, PARTNER, "revoke"));
        assertThrows(org.springframework.dao.DataAccessException.class, () -> jdbc.update("insert into security_audit_events(id,event_type,actor_subject,provider,detail,occurred_at,machine_subject,partner_identifier,correlation_id,outcome) values (?,'M2M_REVOCATION_RECONCILED',?,null,'test',now(),?,?,?,'ABSENT')", UUID.randomUUID(), ORIGINAL, client, PARTNER, "revoke"));
        assertThat(count(client)).isZero();
    }
}
