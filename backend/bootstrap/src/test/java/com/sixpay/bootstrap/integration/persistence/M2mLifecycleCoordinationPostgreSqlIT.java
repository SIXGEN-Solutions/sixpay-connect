package com.sixpay.bootstrap.integration.persistence;

import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.administration.application.service.M2mLifecycleCoordinationService;
import com.sixpay.administration.infrastructure.persistence.JdbcM2mLifecycleCoordinationAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.flywaydb.core.Flyway;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import javax.sql.DataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

@SpringJUnitConfig(M2mLifecycleCoordinationPostgreSqlIT.TestApplication.class)
@Testcontainers
class M2mLifecycleCoordinationPostgreSqlIT {
    // Only the actual persistence dependencies: no Boot module auto-configuration.
    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TestApplication {
        @Bean DataSource dataSource() {
            String url = POSTGRES.getJdbcUrl();
            return new DriverManagerDataSource(
                    url + (url.contains("?") ? "&" : "?") + "currentSchema=sixpay",
                    POSTGRES.getUsername(), POSTGRES.getPassword());
        }
        @Bean(initMethod = "migrate") Flyway flyway(DataSource dataSource) {
            return Flyway.configure().dataSource(dataSource)
                    .schemas("sixpay").defaultSchema("sixpay").createSchemas(true)
                    .locations("classpath:db/migration").outOfOrder(true)
                    .validateOnMigrate(true).baselineOnMigrate(false).cleanDisabled(true)
                    .load();
        }
        @Bean @DependsOn("flyway") JdbcTemplate jdbcTemplate(DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }
        @Bean JdbcTransactionManager transactionManager(DataSource dataSource) {
            return new JdbcTransactionManager(dataSource);
        }
        @Bean com.sixpay.administration.application.service.M2mRevocationRecoveryCoordinationService recovery(JdbcTemplate jdbc) {
            // Test-only Security boundary. Real Security evidence was qualified in B.1/B.2.
            return new com.sixpay.administration.application.service.M2mRevocationRecoveryCoordinationService(
                    new JdbcM2mLifecycleCoordinationAdapter(jdbc), (client, partner, correlation, actor) -> true);
        }
        @Bean M2mLifecycleCoordinationService coordination(JdbcTemplate jdbc) {
            return new M2mLifecycleCoordinationService(new JdbcM2mLifecycleCoordinationAdapter(jdbc));
        }
    }
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("sixpay_d12").withUsername("sixpay").withPassword("sixpay-test");
    @Autowired M2mLifecycleCoordinationService service;
    @Autowired JdbcTemplate jdbc;
    static String unique() { return UUID.randomUUID().toString(); }
    Operation reserve(String client, Kind kind) { return service.reserve(client,"P",unique(),"admin",kind).orElseThrow(); }
    @Test void migrationAndPersistentCas() {
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM sixpay.flyway_schema_history WHERE version='808' AND success", Integer.class));
        String client=unique(); var op=reserve(client,Kind.PROVISIONING);
        assertTrue(service.reserve(client,"P",unique(),"admin",Kind.ACTIVATION).isEmpty());
        var active=service.transition(op.id(),0,State.RESERVED,State.IN_FLIGHT);
        assertEquals(active,service.find(op.id()).orElseThrow());
        assertThrows(IllegalStateException.class,()->service.transition(op.id(),0,State.RESERVED,State.IN_FLIGHT));
        service.transition(op.id(),1,State.IN_FLIGHT,State.COMPLETED);
        assertEquals(State.COMPLETED,service.find(op.id()).orElseThrow().state());
        assertTrue(service.reserve(client,"P",op.correlation(),"admin",Kind.ACTIVATION).isEmpty());
        assertTrue(service.reserve(client,"OTHER",unique(),"admin",Kind.ACTIVATION).isEmpty());
        reserve(client,Kind.ACTIVATION);
    }
    @Test void unresolvedRetainsExclusivity() {
        String client=unique(); var op=reserve(client,Kind.ROTATION);
        service.transition(op.id(),0,State.RESERVED,State.IN_FLIGHT);
        service.transition(op.id(),1,State.IN_FLIGHT,State.UNRESOLVED);
        assertTrue(service.reserve(client,"P",unique(),"admin",Kind.ENTITLEMENTS).isEmpty());
        reserve(unique(),Kind.ENTITLEMENTS);
    }
    @Test void revocationCanReserveWhileOrdinaryOperationIsInFlight() {
        String client=unique(); var op=reserve(client,Kind.ACTIVATION);
        service.transition(op.id(),0,State.RESERVED,State.IN_FLIGHT);
        var revoke=reserve(client,Kind.REVOCATION);
        assertThrows(IllegalStateException.class,()->service.transition(op.id(),1,State.IN_FLIGHT,State.COMPLETED));
        service.transition(op.id(),1,State.IN_FLIGHT,State.UNRESOLVED);
        service.transition(revoke.id(),0,State.RESERVED,State.IN_FLIGHT);
        service.transition(revoke.id(),1,State.IN_FLIGHT,State.COMPLETED);
        assertTrue(service.reserve(client,"P",unique(),"admin",Kind.ROTATION).isEmpty());
    }
    @Test void legacyUnresolvedActivationAndRevocationBlockNewOrdinaryClaims() {
        String client = unique();
        jdbc.update("INSERT INTO administration_m2m_activation_operations(client_id,partner_identifier,correlation_id,actor_subject,status) VALUES (?,?,?,?,?)",
                client, "P", unique(), "admin", "UNKNOWN");
        assertTrue(service.reserve(client,"P",unique(),"admin",Kind.ROTATION).isEmpty());
        String revoked = unique();
        jdbc.update("INSERT INTO administration_m2m_emergency_revocations(client_id,partner_identifier,correlation_id,actor_subject,status) VALUES (?,?,?,?,?)",
                revoked, "P", unique(), "admin", "COMPLETED");
        assertTrue(service.reserve(revoked,"P",unique(),"admin",Kind.ENTITLEMENTS).isEmpty());
    }
    @Test void currentClaimIsRevalidatedAfterRevocationAndCanBeFoundByCorrelation() {
        String client = unique();
        var op = reserve(client, Kind.ROTATION);
        var active = service.transition(op.id(),0,State.RESERVED,State.IN_FLIGHT);
        assertEquals(active, service.find(client,op.correlation()).orElseThrow());
        service.requireCurrent(active);
        reserve(client,Kind.REVOCATION);
        assertThrows(IllegalStateException.class, () -> service.requireCurrent(active));
    }
    @Test void completedActivationCannotBeVerifiedDuringAnotherOrdinaryOperation() {
        for (Kind kind : new Kind[]{Kind.ENTITLEMENTS, Kind.ROTATION, Kind.PROVISIONING}) {
            String client = unique();
            var activation = reserve(client, Kind.ACTIVATION);
            var active = service.transition(activation.id(), 0, State.RESERVED, State.IN_FLIGHT);
            var completed = service.transition(active.id(), 1, State.IN_FLIGHT, State.COMPLETED);
            service.requireCurrent(completed);
            var competing = reserve(client, kind);
            assertThrows(IllegalStateException.class, () -> service.requireCurrent(completed));
            service.transition(competing.id(), 0, State.RESERVED, State.IN_FLIGHT);
            assertThrows(IllegalStateException.class, () -> service.requireCurrent(completed));
            service.transition(competing.id(), 1, State.IN_FLIGHT, State.COMPLETED);
            service.requireCurrent(completed);
        }
    }
    @Test void concurrentDifferentKindsOnlyOneWins() throws Exception {
        String client=unique(); var ready=new CountDownLatch(2); var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->{ready.countDown(); if(!start.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("barrier"); return service.reserve(client,"P",unique(),"admin",Kind.ACTIVATION).isPresent();});
            var b=pool.submit(()->{ready.countDown(); if(!start.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("barrier"); return service.reserve(client,"P",unique(),"admin",Kind.ROTATION).isPresent();});
            try { assertTrue(ready.await(10,TimeUnit.SECONDS)); } finally { start.countDown(); }
            assertNotEquals(a.get(30,TimeUnit.SECONDS),b.get(30,TimeUnit.SECONDS));
        }
    }

    @Autowired com.sixpay.administration.application.service.M2mRevocationRecoveryCoordinationService recovery;
    @Autowired JdbcTransactionManager transactionManager;

    Operation unresolvedRevocation(String client) {
        var op = reserve(client, Kind.REVOCATION);
        service.transition(op.id(),0,State.RESERVED,State.IN_FLIGHT);
        var unresolved = service.transition(op.id(),1,State.IN_FLIGHT,State.UNRESOLVED);
        jdbc.update("INSERT INTO administration_m2m_emergency_revocations(client_id,partner_identifier,correlation_id,actor_subject,status) VALUES (?,?,?,?,?)",
                client, "P", op.correlation(), "admin", "REMOTE_IN_FLIGHT");
        return unresolved;
    }
    Operation claimRevocation(Operation op) {
        return recovery.claim(op.client(),op.partner(),op.correlation(),op.state(),op.version(),(observed,interrupted)->!interrupted && op.equals(observed));
    }
    @Test void revocationRecoveryClaimAndReclaimPreserveBarriers() {
        var op = unresolvedRevocation(unique());
        var claimed = claimRevocation(op);
        assertEquals(State.RECOVERY_IN_FLIGHT,claimed.state()); assertEquals(3,claimed.version());
        assertEquals(op.actor(),claimed.actor()); assertEquals(op.correlation(),claimed.correlation());
        assertThrows(IllegalStateException.class,()->claimRevocation(op));
        assertThrows(IllegalStateException.class,()->recovery.claim(op.client(),"P",op.correlation(),claimed.state(),3,(o,i)->false));
        var reclaimed = recovery.claim(op.client(),"P",op.correlation(),claimed.state(),3,(o,i)->i && claimed.equals(o));
        assertEquals(4,reclaimed.version());
        assertThrows(IllegalStateException.class,()->service.transition(op.id(),4,State.RECOVERY_IN_FLIGHT,State.COMPLETED));
        assertThrows(IllegalStateException.class,()->service.transition(op.id(),4,State.RECOVERY_IN_FLIGHT,State.UNRESOLVED));
        assertTrue(service.reserve(op.client(),"P",unique(),"admin",Kind.ROTATION).isEmpty());
        assertEquals(Boolean.TRUE,jdbc.queryForObject("SELECT revocation_reserved FROM administration_m2m_lifecycle_clients WHERE client_id=?",Boolean.class,op.client()));
        assertEquals("REMOTE_IN_FLIGHT",jdbc.queryForObject("SELECT status FROM administration_m2m_emergency_revocations WHERE client_id=?",String.class,op.client()));
        var tx = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        assertThrows(IllegalStateException.class,()->tx.executeWithoutResult(s->recovery.requireCurrentClaim(claimed)));
        tx.executeWithoutResult(s->recovery.requireCurrentClaim(reclaimed));
    }
    @Test void twoRevocationRecoverersOnlyOneWins() throws Exception {
        var op = unresolvedRevocation(unique());
        assertSingleRecoveryWinner(op,false);
        var current = service.find(op.id()).orElseThrow();
        assertEquals(3,current.version());
        assertSingleRecoveryWinner(current,true);
        assertEquals(4,service.find(op.id()).orElseThrow().version());
    }
    void assertSingleRecoveryWinner(Operation op, boolean interrupted) throws Exception {
        var ready = new CountDownLatch(2); var start = new CountDownLatch(1);
        java.util.concurrent.Callable<Boolean> attempt = () -> {
            ready.countDown(); if (!start.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("barrier");
            try {
                recovery.claim(op.client(),op.partner(),op.correlation(),op.state(),op.version(),
                        (observed,reclaim)->interrupted==reclaim && op.equals(observed));
                return true;
            } catch (IllegalStateException refused) { return false; }
        };
        try(var pool = Executors.newFixedThreadPool(2)) {
            var a=pool.submit(attempt); var b=pool.submit(attempt);
            try { assertTrue(ready.await(10,TimeUnit.SECONDS)); } finally { start.countDown(); }
            assertNotEquals(a.get(30,TimeUnit.SECONDS),b.get(30,TimeUnit.SECONDS));
        }
    }
    @Test void missingGuardDoesNotBackfill() {
        String client=unique();
        assertThrows(IllegalStateException.class,()->recovery.claim(client,"P","C",State.UNRESOLVED,2,(o,i)->true));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM administration_m2m_lifecycle_clients WHERE client_id=?",Integer.class,client));
    }
    @Test void legacyOrdinaryBlocksRevocationRecovery() {
        var op=unresolvedRevocation(unique());
        jdbc.update("INSERT INTO administration_m2m_secret_rotations(client_id,partner_identifier,correlation_id,actor_subject,status) VALUES (?,?,?,?,?)",
                op.client(),"P",unique(),"admin","REMOTE_IN_FLIGHT");
        assertThrows(IllegalStateException.class,()->claimRevocation(op));
        assertEquals(op,service.find(op.id()).orElseThrow());
    }
    @Test void ordinaryD12BlocksRevocationRecovery() {
        String client=unique(); reserve(client,Kind.ACTIVATION);
        var op=unresolvedRevocation(client);
        assertThrows(IllegalStateException.class,()->claimRevocation(op));
        assertEquals(op,service.find(op.id()).orElseThrow());
    }
}
