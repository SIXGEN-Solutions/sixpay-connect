package com.sixpay.bootstrap.integration.persistence;

import com.sixpay.SixpayApplication;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.*;
import com.sixpay.administration.application.service.M2mLifecycleCoordinationService;
import com.sixpay.administration.application.service.M2mRevocationRecoveryCoordinationService;
import com.sixpay.administration.application.service.M2mRevocationAtomicFinalizationService;
import com.sixpay.administration.infrastructure.persistence.JdbcM2mLifecycleCoordinationAdapter;
import com.sixpay.security.application.port.input.PartnerM2mRevocationAuditEvidenceQuery;
import com.sixpay.security.application.port.input.PartnerM2mRevocationReconciliationAuditUseCase;
import java.time.Instant;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

/** Real PostgreSQL / Flyway atomic finalization with actual Security audit and synthetic provider proof.
 * No HTTP or Keycloak provisioning is exercised.
 */
@SpringBootTest(
        classes = {SixpayApplication.class, M2mRevocationAtomicFinalizationIT.Wiring.class},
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
@Testcontainers
class M2mRevocationAtomicFinalizationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("sixpay_revocation_atomic")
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


    @Autowired M2mRevocationRecoveryCoordinationService coordination;
    @Autowired M2mRevocationAtomicFinalizationService finalizer;
    @Autowired Faults faults;
    @Autowired M2mLifecycleCoordinationService lifecycle;
    private static final String PARTNER = "M2M_IT_ACTIVE";
    private static final String ORIGINAL = "m2m-it-admin";
    private static final String REALM = "local-realm";

    enum Fault { NONE, AFTER_SPECIALIZED, AFTER_D12, BEFORE_AUDIT, AFTER_AUDIT }
    static class Faults {
        volatile Fault current = Fault.NONE;
        void failAt(Fault expected) {
            if (current == expected) throw new IllegalStateException("synthetic " + expected);
        }
    }
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class Wiring {
        @PersistenceContext EntityManager em;
        @org.springframework.context.annotation.Bean Faults b5TestFaults() { return new Faults(); }
        @org.springframework.context.annotation.Bean JdbcM2mLifecycleCoordinationAdapter b5TestRecoveryStore(JdbcTemplate jdbc, Faults faults) {
            return new JdbcM2mLifecycleCoordinationAdapter(jdbc) {
                @Override public boolean completeSpecializedRevocation(Operation op) {
                    boolean changed = super.completeSpecializedRevocation(op);
                    if (changed) faults.failAt(Fault.AFTER_SPECIALIZED);
                    return changed;
                }
                @Override public boolean transition(Operation op, State next) {
                    boolean changed = super.transition(op, next);
                    if (changed && op.kind() == Kind.REVOCATION && op.state() == State.RECOVERY_IN_FLIGHT
                            && next == State.COMPLETED) faults.failAt(Fault.AFTER_D12);
                    return changed;
                }
            };
        }
        @org.springframework.context.annotation.Bean M2mLifecycleCoordinationService b5TestLifecycle(JdbcM2mLifecycleCoordinationAdapter store) {
            return new M2mLifecycleCoordinationService(store);
        }
        @org.springframework.context.annotation.Bean M2mRevocationRecoveryCoordinationService b5TestCoordination(
                JdbcM2mLifecycleCoordinationAdapter store, PartnerM2mRevocationAuditEvidenceQuery evidence) {
            return new M2mRevocationRecoveryCoordinationService(store, evidence);
        }
        @org.springframework.context.annotation.Bean M2mRevocationAtomicFinalizationService b5TestFinalizer(
                JdbcM2mLifecycleCoordinationAdapter store, M2mRevocationRecoveryCoordinationService coordination,
                PartnerM2mRevocationReconciliationAuditUseCase audit, Faults faults, JdbcTemplate jdbc) {
            return new M2mRevocationAtomicFinalizationService(store, coordination, (client, partner, correlation, actor, proof) -> {
                faults.failAt(Fault.BEFORE_AUDIT);
                audit.record(client,partner,correlation,actor,proof);
                // Real Security JPA insert must participate in the same PostgreSQL transaction as both JDBC writes.
                em.flush();
                assertThat(jdbc.queryForObject("select count(*) from security_audit_events where machine_subject=? and event_type='M2M_REVOCATION_RECONCILED'", Integer.class, client)).isEqualTo(1);
                faults.failAt(Fault.AFTER_AUDIT);
            }, REALM);
        }
    }

    private Operation claimed() {
        faults.current = Fault.NONE;
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser(ORIGINAL, ORIGINAL, Set.of("ROLE_ADMIN")));
        String client = "it-atomic-" + UUID.randomUUID();
        String correlation = "revoke-" + UUID.randomUUID();
        management.createDisabled(client, PARTNER, "create");
        management.enable(client, PARTNER, "enable");
        var reserved = lifecycle.reserve(client, PARTNER, correlation, ORIGINAL, Kind.REVOCATION).orElseThrow();
        lifecycle.transition(reserved.id(), 0, State.RESERVED, State.IN_FLIGHT);
        jdbc.update("insert into administration_m2m_emergency_revocations(client_id,partner_identifier,correlation_id,actor_subject,status) values (?,?,?,?,'REMOTE_IN_FLIGHT')", client, PARTNER, correlation, ORIGINAL);
        management.emergencyRevoke(client, PARTNER, correlation);
        lifecycle.transition(reserved.id(), 1, State.IN_FLIGHT, State.UNRESOLVED);
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("recovery-admin", "recovery-admin", Set.of("ROLE_ADMIN")));
        return coordination.claim(client, PARTNER, correlation, State.UNRESOLVED, 2, (op, interrupted) -> true);
    }
    private Proof proof(Operation claim, Confinement outcome) {
        return new Proof(new Target(claim.client(), claim.partner(), claim.correlation(), claim.id(), claim.version()),
                REALM, Instant.now(), UUID.randomUUID(), outcome,
                outcome == Confinement.DISABLED ? UUID.randomUUID() : null);
    }
    private int auditCount(Operation op) {
        return jdbc.queryForObject("select count(*) from security_audit_events where machine_subject=? and event_type='M2M_REVOCATION_RECONCILED'", Integer.class, op.client());
    }
    private void assertUnchanged(Operation claim) {
        assertThat(lifecycle.find(claim.id()).orElseThrow()).isEqualTo(claim);
        assertThat(jdbc.queryForObject("select status from administration_m2m_emergency_revocations where client_id=?", String.class, claim.client())).isEqualTo("REMOTE_IN_FLIGHT");
        assertThat(auditCount(claim)).isZero();
        assertBarriers(claim);
    }
    private void assertBarriers(Operation claim) {
        assertThat(jdbc.queryForObject("select revocation_reserved from administration_m2m_lifecycle_clients where client_id=?", Boolean.class, claim.client())).isTrue();
        assertThat(management.isEmergencyRevoked(claim.client())).isTrue();
        assertThat(management.findAdministrative(claim.client()).orElseThrow().enabled()).isFalse();
        assertThat(jdbc.queryForObject("select actor_subject from administration_m2m_emergency_revocations where client_id=?", String.class, claim.client())).isEqualTo(ORIGINAL);
        assertThat(jdbc.queryForObject("select actor_subject from security_audit_events where machine_subject=? and event_type='M2M_LINK_DISABLED' and outcome='REVOKED'", String.class, claim.client())).isEqualTo(ORIGINAL);
    }
    private void assertCompleted(Operation claim, Confinement outcome) {
        var completed = lifecycle.find(claim.id()).orElseThrow();
        assertThat(completed).isEqualTo(new Operation(claim.id(),claim.client(),claim.partner(),claim.correlation(),claim.actor(),Kind.REVOCATION,State.COMPLETED,claim.version()+1));
        assertThat(jdbc.queryForObject("select status from administration_m2m_emergency_revocations where client_id=?", String.class, claim.client())).isEqualTo("COMPLETED");
        assertThat(auditCount(claim)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select outcome from security_audit_events where machine_subject=? and event_type='M2M_REVOCATION_RECONCILED'", String.class, claim.client())).isEqualTo(outcome.name());
        assertThat(jdbc.queryForObject("select actor_subject from security_audit_events where machine_subject=? and event_type='M2M_REVOCATION_RECONCILED'", String.class, claim.client())).isEqualTo("recovery-admin");
        assertBarriers(claim);
    }
    @Test void absentCommitsAllThreeWritesAndRejectsReplay() {
        var claim = claimed(); var p = proof(claim, Confinement.ABSENT);
        assertThat(finalizer.complete(claim,p,c -> true).state()).isEqualTo(State.COMPLETED);
        assertCompleted(claim, Confinement.ABSENT);
        assertThrows(IllegalStateException.class, () -> finalizer.complete(claim,p,c -> true));
        assertCompleted(claim, Confinement.ABSENT);
    }
    @Test void disabledCommitsAllThreeWrites() {
        var claim = claimed();
        finalizer.complete(claim,proof(claim,Confinement.DISABLED),c -> true);
        assertCompleted(claim, Confinement.DISABLED);
    }
    private void rollbackAt(Fault fault) {
        var claim = claimed(); var p = proof(claim, Confinement.ABSENT);
        faults.current = fault;
        try {
            var ex = assertThrows(IllegalStateException.class, () -> finalizer.complete(claim,p,c -> true));
            assertThat(ex.getMessage()).isEqualTo("synthetic " + fault);
        } finally { faults.current = Fault.NONE; }
        assertUnchanged(claim);
    }
    @Test void failureAfterSpecializedRollsBack() { rollbackAt(Fault.AFTER_SPECIALIZED); }
    @Test void failureAfterD12RollsBack() { rollbackAt(Fault.AFTER_D12); }
    @Test void failureBeforeAuditRollsBack() { rollbackAt(Fault.BEFORE_AUDIT); }
    @Test void failureAfterFlushedAuditRollsBack() { rollbackAt(Fault.AFTER_AUDIT); }
    @Test void lossOfQuiescenceBeforeCommitRollsBackAllWrites() {
        var claim = claimed(); var checks = new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(IllegalStateException.class, () -> finalizer.complete(claim,proof(claim,Confinement.ABSENT),c -> checks.incrementAndGet() == 1));
        assertThat(checks.get()).isEqualTo(2);
        assertUnchanged(claim);
    }
    @Test void staleClaimAndStaleProofDoNotWrite() {
        var previous = claimed();
        var current = coordination.claim(previous.client(),previous.partner(),previous.correlation(),State.RECOVERY_IN_FLIGHT,previous.version(),(op,interrupted)->true);
        assertThrows(IllegalStateException.class, () -> finalizer.complete(previous,proof(previous,Confinement.ABSENT),c -> true));
        var p = proof(current,Confinement.ABSENT);
        var stale = new Proof(p.target(),p.realm(),Instant.now().minusSeconds(61),p.visibilityEvidenceReference(),p.confinement(),null);
        assertThrows(IllegalStateException.class, () -> finalizer.complete(current,stale,c -> true));
        assertUnchanged(current);
    }
    @Test void contradictorySecurityEvidenceAfterClaimBlocksFinalization() {
        var claim = claimed();
        jdbc.update("insert into security_audit_events(id,event_type,actor_subject,provider,occurred_at,machine_subject,partner_identifier,correlation_id,outcome) values (?,'M2M_LINK_ENABLED',?,'SIXPAY',now()+interval '1 second',?,?,?,'ENABLED')", UUID.randomUUID(), ORIGINAL, claim.client(), PARTNER, "contradiction");
        assertThrows(IllegalStateException.class, () -> finalizer.complete(claim,proof(claim,Confinement.ABSENT),c -> true));
        assertUnchanged(claim);
    }
    @Test void concurrentFinalizersOnlyOneCommits() throws Exception {
        var claim = claimed(); var ready = new CountDownLatch(2); var start = new CountDownLatch(1);
        Callable<Boolean> action = () -> {
            ready.countDown();
            if (!start.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("barrier timeout");
            try { finalizer.complete(claim,proof(claim,Confinement.ABSENT),c -> true); return true; }
            catch (IllegalStateException conflict) { return false; }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var one = pool.submit(action); var two = pool.submit(action);
            try { assertThat(ready.await(10,TimeUnit.SECONDS)).isTrue(); } finally { start.countDown(); }
            assertThat(one.get(30,TimeUnit.SECONDS)).isNotEqualTo(two.get(30,TimeUnit.SECONDS));
        }
        assertCompleted(claim, Confinement.ABSENT);
    }
    @Test void databaseCommitFailureRollsBackAllThreeWrites() {
        var claim = claimed();
        // Disposable test DB only: a deferred constraint trigger fails at physical COMMIT.
        jdbc.execute("""
            CREATE FUNCTION sixpay.test_b5_commit_failure() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
                IF NEW.status = 'COMPLETED' AND NEW.client_id = TG_ARGV[0] THEN
                    RAISE EXCEPTION 'synthetic deferred commit failure' USING ERRCODE = '23514';
                END IF;
                RETURN NEW;
            END;
            $$
            """);
        try {
            // The client is generated locally (fixed prefix + UUID), never input or production data.
            jdbc.execute("CREATE CONSTRAINT TRIGGER test_b5_commit_failure AFTER UPDATE ON sixpay.administration_m2m_emergency_revocations DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION sixpay.test_b5_commit_failure('" + claim.client() + "')");
            var ex = assertThrows(RuntimeException.class, () -> finalizer.complete(claim,proof(claim,Confinement.ABSENT),c -> true));
            Throwable cause = ex;
            boolean deferredFailure = false;
            while (cause != null) {
                if (cause instanceof java.sql.SQLException sql && "23514".equals(sql.getSQLState())
                        && sql.getMessage().contains("synthetic deferred commit failure")) deferredFailure = true;
                cause = cause.getCause();
            }
            assertThat(deferredFailure).isTrue();
            assertUnchanged(claim);
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS test_b5_commit_failure ON sixpay.administration_m2m_emergency_revocations");
            jdbc.execute("DROP FUNCTION IF EXISTS sixpay.test_b5_commit_failure()");
        }
    }
}
