package com.sixpay.bootstrap.integration.persistence;

import com.sixpay.SixpayApplication;
import com.sixpay.security.application.exception.M2mEntitlementConflictException;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase.ReplaceCommand;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase.ProjectionFailure;
import com.sixpay.security.application.port.input.M2mEntitlementAuthorizationUseCase;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.application.port.output.PartnerEligibilityPort;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

/** Real PostgreSQL/Flyway; no provider mutation, HTTP exposure or production feature switch. */
@SpringBootTest(classes = SixpayApplication.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.jpa.hibernate.ddl-auto=validate",
                "spring.jpa.properties.hibernate.default_schema=sixpay",
                "spring.flyway.enabled=true", "spring.flyway.schemas=sixpay", "spring.flyway.default-schema=sixpay",
                "spring.flyway.create-schemas=true", "spring.flyway.locations=classpath:db/migration",
                "spring.flyway.validate-on-migrate=true", "spring.flyway.baseline-on-migrate=false",
                "spring.flyway.clean-disabled=true", "spring.flyway.out-of-order=true",
                "sixpay.payment.callback.enabled=false", "sixpay.customer.verification.banking.enabled=false",
                "sixpay.notification.operational.email.enabled=false", "sixpay.notification.operational.retry.enabled=false",
                "sixpay.notification.operational.operations.retention-enabled=false",
                "sixpay.notification.operational.operations.metrics-enabled=false",
                "sixpay.accounting.batch.cutoff-zone=Africa/Douala", "sixpay.accounting.batch.cutoff-time=23:59"
        })
@ActiveProfiles("standalone")
@Testcontainers(disabledWithoutDocker = true)
class M2mEntitlementPersistenceIT {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("sixpay_entitlement_it").withUsername("sixpay").withPassword("sixpay-test");
    @DynamicPropertySource static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + "?currentSchema=sixpay");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.datasource.hikari.schema", () -> "sixpay");
    }
    private static final String PARTNER = "M2M_IT_ACTIVE";
    private static final String READ = "payment.read";
    private static final String INITIATE = "payment.initiate";
    @Autowired M2mEntitlementManagementUseCase entitlements;
    @Autowired M2mEntitlementAuthorizationUseCase authorization;
    @Autowired PartnerMachineIdentityManagementUseCase identities;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean CurrentUserProvider users;
    @MockitoBean PartnerEligibilityPort eligibility;
    @MockitoSpyBean SecurityAuditPort audit;

    @BeforeEach void admin() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("m2m-it-admin", "m2m-it-admin", Set.of("ROLE_ADMIN")));
        when(eligibility.isActivePartner(PARTNER)).thenReturn(true);
    }
    private String activeMachine() {
        String client = "it-entitlement-" + UUID.randomUUID();
        identities.createDisabled(client, PARTNER, "create-" + UUID.randomUUID());
        identities.enable(client, PARTNER, "enable-" + UUID.randomUUID());
        return client;
    }
    private ReplaceCommand command(long version, String correlation, String... scopes) {
        return new ReplaceCommand(PARTNER, List.of(scopes), version, correlation, "Synthetic IT reason");
    }
    private int policyCount(String client) {
        return jdbc.queryForObject("select count(*) from security_m2m_entitlement_policies p join security_partner_machine_identities m on m.id=p.machine_identity_id where m.machine_subject=?", Integer.class, client);
    }
    private int auditCount(String client, String correlation) {
        return jdbc.queryForObject("select count(*) from security_audit_events where machine_subject=? and correlation_id=?", Integer.class, client, correlation);
    }
    private void grant(String client, String correlation, String... scopes) {
        entitlements.reserve(client, command(0, correlation, scopes));
        entitlements.confirm(client, PARTNER, correlation, 1, List.of(scopes));
    }
    @Test void migrationNoBackfillAndClosedCatalogue() {
        assertThat(jdbc.queryForObject("select count(*) from sixpay.flyway_schema_history where version='704' and success=true", Integer.class)).isEqualTo(1);
        String client = activeMachine();
        assertThat(entitlements.get(client).version()).isZero();
        assertThat(policyCount(client)).isZero();
        assertThat(authorization.isAuthorized(client, READ)).isFalse();
        assertThrows(IllegalArgumentException.class, () -> entitlements.reserve(client, command(0, "unknown", "payment.*")));
        assertThrows(IllegalArgumentException.class, () -> entitlements.reserve(client, command(0, "duplicate", READ, READ)));
        assertThat(policyCount(client)).isZero();
    }
    @Test void databaseRejectsInvalidScopeAndEvidenceDeletion() {
        String client = activeMachine();
        entitlements.reserve(client, command(0, "pending-db", READ));
        var identityId = identities.findAdministrative(client).orElseThrow().id();
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "insert into security_m2m_entitlement_scopes(machine_identity_id,scope_kind,scope) values (?,'DESIRED','payment.*')", identityId));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "insert into security_m2m_entitlement_scopes(machine_identity_id,scope_kind,scope) values (?,'DESIRED','payment.read')", identityId));
        assertThrows(DataAccessException.class, () -> jdbc.update(
                "delete from security_m2m_entitlement_operations where machine_identity_id=?", identityId));
        assertThat(entitlements.get(client).projectionStatus()).isEqualTo("PENDING");
    }
    @Test void confirmedReplayIsImmutableAfterLaterWithdrawal() {
        String client = activeMachine();
        var first = entitlements.reserve(client, command(0, "grant", READ, INITIATE));
        assertThat(first.replay()).isFalse();
        assertThat(first.policy().projectionStatus()).isEqualTo("PENDING");
        assertThat(first.policy().effectiveScopes()).isEmpty();
        assertThat(authorization.isAuthorized(client, READ)).isFalse();
        assertThat(entitlements.reserve(client, command(0, "grant", INITIATE, READ)).replay()).isTrue();
        assertThat(auditCount(client, "grant")).isEqualTo(1);
        assertThrows(M2mEntitlementConflictException.class, () -> entitlements.reserve(client, command(0, "grant", READ)));
        assertThrows(M2mEntitlementConflictException.class, () -> entitlements.confirm(client, PARTNER, "grant", 1, List.of(READ)));
        var original = entitlements.confirm(client, PARTNER, "grant", 1, List.of(READ, INITIATE));
        assertThat(authorization.isAuthorized(client, READ)).isTrue();
        assertThat(auditCount(client, "grant")).isEqualTo(3);
        assertThrows(M2mEntitlementConflictException.class, () -> entitlements.reserve(client, command(0, "stale", READ)));
        var withdrawal = entitlements.reserve(client, command(1, "remove", INITIATE));
        assertThat(withdrawal.policy().effectiveScopes()).containsExactly(INITIATE);
        assertThat(authorization.isAuthorized(client, READ)).isFalse();
        assertThat(authorization.isAuthorized(client, INITIATE)).isFalse();
        entitlements.confirm(client, PARTNER, "remove", 2, List.of(INITIATE));
        assertThat(authorization.isAuthorized(client, INITIATE)).isTrue();
        assertThat(authorization.isAuthorized(client, READ)).isFalse();
        var replay = entitlements.reserve(client, command(0, "grant", INITIATE, READ));
        assertThat(replay.replay()).isTrue();
        assertThat(replay.policy()).isEqualTo(original);
        assertThat(entitlements.get(client).version()).isEqualTo(2);
        assertThat(auditCount(client, "grant")).isEqualTo(3);
        assertThat(jdbc.queryForObject("select reason from security_m2m_entitlement_operations o join security_partner_machine_identities m on m.id=o.machine_identity_id where m.machine_subject=? and o.correlation_id='grant'", String.class, client)).isEqualTo("Synthetic IT reason");
        assertThrows(DataAccessException.class, () -> jdbc.update("update security_m2m_entitlement_operations set reason='changed' where correlation_id='grant' and machine_identity_id=(select id from security_partner_machine_identities where machine_subject=?)", client));
    }
    @Test void uncertainAndDriftBlockAllSubsequentCommands() {
        for (var failure : ProjectionFailure.values()) {
            String client = activeMachine();
            grant(client, "initial", READ);
            entitlements.reserve(client, command(1, "replace", READ, INITIATE));
            var result = entitlements.markUnconfirmed(client, PARTNER, "replace", 2, failure);
            assertThat(result.projectionStatus()).isEqualTo(failure.name());
            assertThat(authorization.isAuthorized(client, READ)).isFalse();
            assertThat(authorization.isAuthorized(client, INITIATE)).isFalse();
            assertThat(entitlements.reserve(client, command(1, "replace", INITIATE, READ)).replay()).isTrue();
            assertThrows(M2mEntitlementConflictException.class, () -> entitlements.reserve(client, command(2, "new", READ)));
            assertThrows(M2mEntitlementConflictException.class, () -> entitlements.confirm(client, PARTNER, "replace", 2, List.of(READ, INITIATE)));
        }
    }
    @Test void revocationAndPartnerEligibilityCannotBeBypassed() {
        String client = activeMachine();
        String other = activeMachine();
        grant(client, "initial", READ);
        assertThat(authorization.isAuthorized(other, READ)).isFalse();
        when(eligibility.isActivePartner(PARTNER)).thenReturn(false);
        assertThat(authorization.isAuthorized(client, READ)).isFalse();
        when(eligibility.isActivePartner(PARTNER)).thenReturn(true);
        entitlements.reserve(client, command(1, "pending", READ, INITIATE));
        identities.emergencyRevoke(client, PARTNER, "emergency");
        assertThrows(M2mEntitlementConflictException.class, () -> entitlements.confirm(client, PARTNER, "pending", 2, List.of(READ, INITIATE)));
        assertThat(authorization.isAuthorized(client, READ)).isFalse();
        entitlements.markUnconfirmed(client, PARTNER, "pending", 2, ProjectionFailure.UNKNOWN);
        assertThat(entitlements.get(client).projectionStatus()).isEqualTo("UNKNOWN");
    }
    @Test void disabledIdentityAndOwnershipAndAdminChecks() {
        String client = activeMachine();
        grant(client, "initial", READ);
        identities.disable(client, "disable");
        assertThat(authorization.isAuthorized(client, READ)).isFalse();
        assertThrows(M2mEntitlementConflictException.class, () -> entitlements.reserve(client,
                new ReplaceCommand("OTHER", List.of(READ), 1, "bad-owner", "test")));
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("non-admin", "non-admin", Set.of()));
        assertThrows(AccessDeniedException.class, () -> entitlements.get(client));
        assertThrows(AccessDeniedException.class, () -> entitlements.reserve(client, command(1, "denied", READ)));
    }
    @Test void auditFailureRollsBackPolicyAndJournal() {
        String client = activeMachine();
        doThrow(new IllegalStateException("synthetic audit failure")).when(audit).record(any());
        assertThrows(IllegalStateException.class, () -> entitlements.reserve(client, command(0, "rollback", READ)));
        assertThat(policyCount(client)).isZero();
        assertThat(auditCount(client, "rollback")).isZero();
        assertThat(jdbc.queryForObject("select count(*) from security_m2m_entitlement_operations o join security_partner_machine_identities m on m.id=o.machine_identity_id where m.machine_subject=?", Integer.class, client)).isZero();
    }
    @Test void completeWithdrawalAndFailedConfirmationRemainFailClosed() {
        String client = activeMachine();
        grant(client, "initial", READ);
        var pending = entitlements.reserve(client, command(1, "withdraw-all"));
        assertThat(pending.policy().desiredScopes()).isEmpty();
        assertThat(pending.policy().effectiveScopes()).isEmpty();
        assertThat(authorization.isAuthorized(client, READ)).isFalse();
        var empty = entitlements.confirm(client, PARTNER, "withdraw-all", 2, List.of());
        assertThat(empty.projectionStatus()).isEqualTo("CONFIRMED");
        assertThat(empty.effectiveScopes()).isEmpty();
        entitlements.reserve(client, command(2, "new-grant", INITIATE));
        doThrow(new IllegalStateException("synthetic audit failure")).when(audit).record(any());
        assertThrows(IllegalStateException.class, () -> entitlements.confirm(client, PARTNER, "new-grant", 3, List.of(INITIATE)));
        assertThat(entitlements.get(client).projectionStatus()).isEqualTo("PENDING");
        assertThat(entitlements.get(client).effectiveScopes()).isEmpty();
        assertThat(authorization.isAuthorized(client, INITIATE)).isFalse();
        assertThat(auditCount(client, "new-grant")).isEqualTo(1);
    }
    @Test void concurrentDifferentCorrelationsHaveExactlyOneReservation() throws Exception {
        String client = activeMachine();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        java.util.function.Function<String, Callable<Boolean>> task = correlation -> () -> {
            ready.countDown();
            if (!go.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
            try { return !entitlements.reserve(client, command(0, correlation, READ)).replay(); }
            catch (M2mEntitlementConflictException conflict) { return false; }
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(task.apply("race-1"));
            var second = executor.submit(task.apply("race-2"));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        } finally { go.countDown(); }
        assertThat(entitlements.get(client).version()).isEqualTo(1);
        assertThat(auditCount(client, "race-1") + auditCount(client, "race-2")).isEqualTo(1);
    }
}
