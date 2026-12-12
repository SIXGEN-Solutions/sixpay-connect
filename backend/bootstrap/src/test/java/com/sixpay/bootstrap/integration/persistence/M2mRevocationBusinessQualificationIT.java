package com.sixpay.bootstrap.integration.persistence;

import com.sixpay.SixpayApplication;
import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase;
import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase.*;
import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort;
import com.sixpay.administration.application.port.output.M2mRevocationOperationalEvidencePort;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpExchange;
import java.net.InetSocketAddress;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.springframework.aop.support.AopUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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
        classes = {SixpayApplication.class, M2mRevocationBusinessQualificationIT.Wiring.class},
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "sixpay.administration.keycloak.enabled=true",
                "sixpay.administration.m2m-recovery.maintenance-enabled=true",
                "sixpay.administration.keycloak.realm=local-realm",
                "sixpay.administration.keycloak.admin-client-id=b7-admin",
                "sixpay.administration.keycloak.admin-client-secret=synthetic-b7-secret",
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
class M2mRevocationBusinessQualificationIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine")
            .withDatabaseName("sixpay_revocation_b7")
            .withUsername("sixpay")
            .withPassword("sixpay-test");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("sixpay.administration.keycloak.base-url", M2mRevocationBusinessQualificationIT::providerUrl);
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



    @Autowired PartnerM2mRevocationReconciliationUseCase useCase;
    @Autowired M2mLifecycleCoordinationService lifecycle;
    @Autowired M2mRevocationRecoveryCoordinationService coordination;
    @Autowired M2mRevocationAtomicFinalizationService finalizer;
    @Autowired TestEvidence fixtures;
    static final String PARTNER = "M2M_IT_ACTIVE", ORIGINAL = "m2m-it-admin";
    static final String REALM = "local-realm", ADMIN = "b7-admin";
    static final UUID ADMIN_ID = UUID.randomUUID();
    static HttpServer server;
    static volatile TestEvidence active;

    static synchronized String providerUrl() {
        if (server == null) {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
                server.createContext("/", exchange -> {
                    try {
                        var f = active;
                        String path = exchange.getRequestURI().getPath();
                        String query = exchange.getRequestURI().getRawQuery();
                        String method = exchange.getRequestMethod();
                        if (f == null) { reply(exchange,503,"{}"); return; }
                        f.requests.incrementAndGet();
                        if (method.equals("POST") && path.equals("/realms/"+REALM+"/protocol/openid-connect/token")) {
                            exchange.getRequestBody().readAllBytes();
                            reply(exchange,200,"{\"access_token\":\"b7-test-token\"}"); return;
                        }
                        if (!method.equals("GET")) { f.mutations.incrementAndGet(); reply(exchange,405,"{}"); return; }
                        if (!"Bearer b7-test-token".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                            reply(exchange,401,"{}"); return;
                        }
                        String clients = "/admin/realms/"+REALM+"/clients";
                        if (path.equals(clients) && query != null && query.contains("clientId="+ADMIN+"&") && query.contains("search=false")) {
                            reply(exchange,200,"[{\"id\":\""+ADMIN_ID+"\",\"clientId\":\""+ADMIN+"\",\"enabled\":true}]"); return;
                        }
                        if (path.equals(clients) && query != null && query.contains("clientId="+f.client+"&") && query.contains("search=false")) {
                            f.targetReads.incrementAndGet();
                            if (f.providerFailure) { reply(exchange,503,"{}"); return; }
                            reply(exchange,200,f.disabled ? "["+f.disabledJson()+"]" : "[]"); return;
                        }
                        if (path.equals(clients+"/"+f.providerId) && f.disabled) { reply(exchange,200,f.disabledJson()); return; }
                        reply(exchange,404,"{}");
                    } finally { exchange.close(); }
                });
                server.start();
            } catch (java.io.IOException ex) { throw new IllegalStateException(ex); }
        }
        return "http://127.0.0.1:"+server.getAddress().getPort();
    }
    static void reply(HttpExchange exchange,int status,String body) throws java.io.IOException {
        byte[] bytes=body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type","application/json");
        exchange.sendResponseHeaders(status,bytes.length);
        exchange.getResponseBody().write(bytes);
    }
    @AfterAll static void stopProvider() { if(server!=null) { server.stop(0); server=null; } }

    static class TestEvidence {
        final JdbcTemplate jdbc;
        final AtomicBoolean held=new AtomicBoolean();
        final AtomicInteger requests=new AtomicInteger(), mutations=new AtomicInteger(), targetReads=new AtomicInteger(), corroborations=new AtomicInteger();
        volatile String client;
        volatile UUID providerId;
        volatile boolean disabled, providerFailure, denyLease, denyIam, denyDiagnosis, loseAfterRead;
        TestEvidence(JdbcTemplate jdbc) { this.jdbc=jdbc; }
        String disabledJson() { return "{\"id\":\""+providerId+"\",\"clientId\":\""+client+"\",\"enabled\":false,\"attributes\":{\"sixpay.prov2.managed\":\"true\"}}"; }
        void reset(String c) {
            assertThat(held.get()).isFalse(); client=c; providerId=UUID.randomUUID();
            disabled=providerFailure=denyLease=denyIam=denyDiagnosis=loseAfterRead=false;
            requests.set(0); mutations.set(0); targetReads.set(0); corroborations.set(0);
        }
        Optional<M2mRevocationOperationalEvidencePort.Lease> acquire(Command command,String actor) {
            if (denyLease || !client.equals(command.clientId()) || !held.compareAndSet(false,true)) return Optional.empty();
            return Optional.of(new M2mRevocationOperationalEvidencePort.Lease() {
                public boolean confirmsBeforeClaim(Operation op,boolean interrupted) {
                    return held.get() && op.client().equals(client) && op.version()==command.expectedVersion() && (!interrupted || !denyDiagnosis);
                }
                public boolean confirmsClaim(Operation op) {
                    return held.get() && op.client().equals(client) && op.version()==command.expectedVersion()+1 && !(loseAfterRead && targetReads.get()>0);
                }
                public void close() { held.set(false); }
            });
        }
        Optional<IndependentKeycloakVisibilityPort.Corroboration> corroborate(IndependentKeycloakVisibilityPort.Check check) {
            corroborations.incrementAndGet();
            // Called on the actual orchestrator thread, before provider transport.
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(TransactionSynchronizationManager.isSynchronizationActive()).isFalse();
            assertThat(held.get()).isTrue();
            var target=check.target();
            assertThat(target.clientId()).isEqualTo(client);
            assertThat(jdbc.queryForObject("select status from administration_m2m_lifecycle_operations where operation_id=?",String.class,target.operationId())).isEqualTo("RECOVERY_IN_FLIGHT");
            assertThat(jdbc.queryForObject("select version from administration_m2m_lifecycle_operations where operation_id=?",Long.class,target.operationId())).isEqualTo(target.claimVersion());
            if(denyIam) return Optional.empty();
            return Optional.of(new IndependentKeycloakVisibilityPort.Corroboration(check,UUID.randomUUID(),Instant.now(),disabled?Confinement.DISABLED:Confinement.ABSENT,disabled?providerId:null,disabled?providerId:null));
        }
    }
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods=false)
    static class Wiring {
        @org.springframework.context.annotation.Bean TestEvidence b7Fixtures(JdbcTemplate jdbc) { return new TestEvidence(jdbc); }
        @org.springframework.context.annotation.Bean M2mRevocationOperationalEvidencePort b7Operational(TestEvidence f) { return f::acquire; }
        @org.springframework.context.annotation.Bean IndependentKeycloakVisibilityPort b7Iam(TestEvidence f) { return f::corroborate; }
    }
    private Operation historical() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser(ORIGINAL,ORIGINAL,Set.of("ROLE_ADMIN")));
        String client="it-b7-"+UUID.randomUUID(), correlation="revoke-"+UUID.randomUUID();
        fixtures.reset(client); active=fixtures;
        management.createDisabled(client,PARTNER,"create"); management.enable(client,PARTNER,"enable");
        var reserved=lifecycle.reserve(client,PARTNER,correlation,ORIGINAL,Kind.REVOCATION).orElseThrow();
        lifecycle.transition(reserved.id(),0,State.RESERVED,State.IN_FLIGHT);
        jdbc.update("insert into administration_m2m_emergency_revocations(client_id,partner_identifier,correlation_id,actor_subject,status) values (?,?,?,?,'REMOTE_IN_FLIGHT')",client,PARTNER,correlation,ORIGINAL);
        management.emergencyRevoke(client,PARTNER,correlation);
        var op=lifecycle.transition(reserved.id(),1,State.IN_FLIGHT,State.UNRESOLVED);
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("recovery-admin","recovery-admin",Set.of("ROLE_ADMIN")));
        return op;
    }
    Command command(Operation op,long version) { return new Command(op.client(),op.partner(),op.correlation(),"REMOTE_IN_FLIGHT",version); }
    void verifyState(Operation op,State state,long version,int count) {
        var current=lifecycle.find(op.id()).orElseThrow();
        assertThat(current.state()).isEqualTo(state); assertThat(current.version()).isEqualTo(version);
        assertThat(current.actor()).isEqualTo(ORIGINAL); assertThat(current.correlation()).isEqualTo(op.correlation());
        assertThat(jdbc.queryForObject("select status from administration_m2m_emergency_revocations where client_id=?",String.class,op.client())).isEqualTo(state==State.COMPLETED?"COMPLETED":"REMOTE_IN_FLIGHT");
        assertThat(jdbc.queryForObject("select actor_subject from administration_m2m_emergency_revocations where client_id=?",String.class,op.client())).isEqualTo(ORIGINAL);
        assertThat(jdbc.queryForObject("select count(*) from security_audit_events where machine_subject=? and event_type='M2M_REVOCATION_RECONCILED'",Integer.class,op.client())).isEqualTo(count);
        assertThat(jdbc.queryForObject("select revocation_reserved from administration_m2m_lifecycle_clients where client_id=?",Boolean.class,op.client())).isTrue();
        assertThat(management.isEmergencyRevoked(op.client())).isTrue();
        assertThat(management.findAdministrative(op.client()).orElseThrow().enabled()).isFalse();
        assertThat(fixtures.mutations.get()).isZero(); assertThat(fixtures.held.get()).isFalse();
    }
    void success(Operation op,long version,ProviderConfinement outcome) {
        var r=useCase.reconcile(command(op,version));
        assertThat(r.providerConfinement()).isEqualTo(outcome); assertThat(r.lifecycleVersion()).isEqualTo(version+2);
        assertThat(r.machineAssociationEnabled()).isFalse(); assertThat(r.emergencyRevoked()).isTrue(); assertThat(r.revocationReserved()).isTrue();
        assertThat(r.revocationStatus()).isEqualTo("COMPLETED"); assertThat(r.lifecycleStatus()).isEqualTo("COMPLETED");
        verifyState(op,State.COMPLETED,version+2,1);
        assertThat(jdbc.queryForObject("select outcome from security_audit_events where machine_subject=? and event_type='M2M_REVOCATION_RECONCILED'",String.class,op.client())).isEqualTo(outcome.name());
        assertThat(jdbc.queryForObject("select actor_subject from security_audit_events where machine_subject=? and event_type='M2M_REVOCATION_RECONCILED'",String.class,op.client())).isEqualTo("recovery-admin");
    }
    @Autowired com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase consultation;

    @Test void consultationReadsDurableStatesWithoutMutation() {
        var op = historical();
        var page = consultation.list(op.client(), PARTNER, 0, 1);
        assertThat(page.totalElements()).isEqualTo(1);
        assertThat(page.totalPages()).isEqualTo(1);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().operationId()).isEqualTo(op.id());
        assertThat(page.items().getFirst().lifecycleStatus()).isEqualTo("UNRESOLVED");
        assertThat(consultation.list(op.client(), PARTNER, 1, 1).items()).isEmpty();
        assertThat(consultation.list(op.client(), "OTHER_PARTNER", 0, 1).totalElements()).isZero();
        assertThat(fixtures.requests.get()).isZero();
        var absent = consultation.diagnose(op.id()).orElseThrow();
        assertThat(absent.providerObservation().name()).isEqualTo("UNKNOWN");
        assertThat(absent.machineAssociationEnabled()).isFalse();
        assertThat(absent.emergencyRevoked()).isTrue();
        assertThat(absent.revocationReserved()).isTrue();
        assertThat(absent.canReconcile()).isFalse();
        fixtures.disabled = true;
        assertThat(consultation.diagnose(op.id()).orElseThrow().providerObservation().name()).isEqualTo("DISABLED");
        fixtures.providerFailure = true;
        assertThat(consultation.diagnose(op.id()).orElseThrow().providerObservation().name()).isEqualTo("UNKNOWN");
        assertThat(fixtures.corroborations.get()).isZero();
        verifyState(op, State.UNRESOLVED, 2, 0);
        fixtures.providerFailure = false;
        success(op, 2, ProviderConfinement.DISABLED);
        assertThat(consultation.list(op.client(), PARTNER, 0, 1).items()).isEmpty();
        var completed = consultation.diagnose(op.id()).orElseThrow();
        assertThat(completed.operation().lifecycleStatus()).isEqualTo("COMPLETED");
        assertThat(completed.canReconcile()).isFalse();
        verifyState(op, State.COMPLETED, 4, 1);
    }

    @Test void consultationIncludesInterruptedClaim() {
        var op = historical();
        fixtures.providerFailure = true;
        assertThrows(ProofException.class, () -> useCase.reconcile(command(op, 2)));
        int reads = fixtures.requests.get();
        var page = consultation.list(op.client(), PARTNER, 0, 1);
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().lifecycleStatus()).isEqualTo("RECOVERY_IN_FLIGHT");
        assertThat(page.items().getFirst().lifecycleVersion()).isEqualTo(3);
        assertThat(fixtures.requests.get()).isEqualTo(reads);
        verifyState(op, State.RECOVERY_IN_FLIGHT, 3, 0);
    }

    @Test void consultationOrdersPagesByOperationId() {
        historical(); historical();
        var first = consultation.list(null, PARTNER, 0, 1);
        var second = consultation.list(null, PARTNER, 1, 1);
        assertThat(first.totalElements()).isGreaterThanOrEqualTo(2);
        assertThat(first.totalElements()).isEqualTo(second.totalElements());
        assertThat(first.items()).hasSize(1);
        assertThat(second.items()).hasSize(1);
        assertThat(first.items().getFirst().operationId().toString())
                .isLessThan(second.items().getFirst().operationId().toString());
        assertThat(fixtures.requests.get()).isZero();
    }

    @Test void absentWithActualWiringAndDurableClaim() {
        var op=historical(); assertThat(AopUtils.isAopProxy(coordination)).isTrue(); assertThat(AopUtils.isAopProxy(finalizer)).isTrue();
        success(op,2,ProviderConfinement.ABSENT); assertThat(fixtures.requests.get()).isEqualTo(3);
        assertThrows(IllegalStateException.class,()->useCase.reconcile(command(op,4))); assertThat(fixtures.requests.get()).isEqualTo(3); verifyState(op,State.COMPLETED,4,1);
    }
    @Test void disabledWithExactUuidRead() { var op=historical(); fixtures.disabled=true; success(op,2,ProviderConfinement.DISABLED); assertThat(fixtures.requests.get()).isEqualTo(4); }
    @Test void providerFailureAndExplicitReclaim() {
        var op=historical(); fixtures.providerFailure=true;
        assertThrows(ProofException.class,()->useCase.reconcile(command(op,2))); verifyState(op,State.RECOVERY_IN_FLIGHT,3,0); assertThat(fixtures.targetReads.get()).isEqualTo(1);
        fixtures.providerFailure=false; fixtures.denyDiagnosis=true;
        assertThrows(IllegalStateException.class,()->useCase.reconcile(command(op,3))); verifyState(op,State.RECOVERY_IN_FLIGHT,3,0); assertThat(fixtures.targetReads.get()).isEqualTo(1);
        fixtures.denyDiagnosis=false; success(op,3,ProviderConfinement.ABSENT); assertThat(fixtures.targetReads.get()).isEqualTo(2);
    }
    @Test void deniedLeaseDoesNotClaim() { var op=historical(); fixtures.denyLease=true; assertThrows(IllegalStateException.class,()->useCase.reconcile(command(op,2))); verifyState(op,State.UNRESOLVED,2,0); assertThat(fixtures.requests.get()).isZero(); }
    @Test void missingCurrentIamEvidenceAfterClaimNeverCallsNetwork() { var op=historical(); fixtures.denyIam=true; assertThrows(ProofException.class,()->useCase.reconcile(command(op,2))); verifyState(op,State.RECOVERY_IN_FLIGHT,3,0); assertThat(fixtures.requests.get()).isZero(); }
    @Test void lostQuiescenceAfterReadDoesNotComplete() { var op=historical(); fixtures.loseAfterRead=true; assertThrows(IllegalStateException.class,()->useCase.reconcile(command(op,2))); verifyState(op,State.RECOVERY_IN_FLIGHT,3,0); assertThat(fixtures.targetReads.get()).isEqualTo(1); }
    @Test void staleVersionNeverCallsProvider() { var op=historical(); assertThrows(IllegalStateException.class,()->useCase.reconcile(command(op,1))); verifyState(op,State.UNRESOLVED,2,0); assertThat(fixtures.requests.get()).isZero(); }
    @Test void concurrentOrchestratorsOnlyOneCompletes() throws Exception {
        var op=historical(); var ready=new CountDownLatch(2); var start=new CountDownLatch(1);
        Callable<Boolean> task=()->{ ready.countDown(); if(!start.await(10,TimeUnit.SECONDS)) throw new IllegalStateException("barrier"); try {useCase.reconcile(command(op,2)); return true;} catch(IllegalStateException ex) {return false;} };
        try(var pool=Executors.newFixedThreadPool(2)) {var a=pool.submit(task);var b=pool.submit(task);try {assertThat(ready.await(10,TimeUnit.SECONDS)).isTrue();} finally {start.countDown();} assertThat(a.get(30,TimeUnit.SECONDS)).isNotEqualTo(b.get(30,TimeUnit.SECONDS));}
        verifyState(op,State.COMPLETED,4,1); assertThat(fixtures.targetReads.get()).isEqualTo(1);
    }
    @Test void auditFailureRollsBackThroughOrchestrator() {
        var op=historical();
        jdbc.execute("CREATE FUNCTION sixpay.test_b7_audit_failure() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.event_type='M2M_REVOCATION_RECONCILED' AND NEW.machine_subject=TG_ARGV[0] THEN RAISE EXCEPTION 'b7 synthetic audit failure' USING ERRCODE='23514'; END IF; RETURN NEW; END; $$");
        try {
            jdbc.execute("CREATE TRIGGER test_b7_audit_failure BEFORE INSERT ON sixpay.security_audit_events FOR EACH ROW EXECUTE FUNCTION sixpay.test_b7_audit_failure('"+op.client()+"')");
            var ex=assertThrows(RuntimeException.class,()->useCase.reconcile(command(op,2)));
            boolean found=false; for(Throwable c=ex;c!=null;c=c.getCause()) if(c instanceof java.sql.SQLException sql && "23514".equals(sql.getSQLState()) && sql.getMessage().contains("b7 synthetic audit failure")) found=true;
            assertThat(found).isTrue(); verifyState(op,State.RECOVERY_IN_FLIGHT,3,0); assertThat(fixtures.targetReads.get()).isEqualTo(1);
        } finally {jdbc.execute("DROP TRIGGER IF EXISTS test_b7_audit_failure ON sixpay.security_audit_events");jdbc.execute("DROP FUNCTION IF EXISTS sixpay.test_b7_audit_failure()");}
    }
}
