package com.sixpay.bootstrap.integration.persistence;

import com.sixpay.SixpayApplication;
import com.sixpay.administration.application.service.PartnerM2mEntitlementProjectionService;
import com.sixpay.administration.application.port.output.KeycloakM2mEntitlementProjectionPort.ProjectionException;
import com.sixpay.administration.application.port.output.KeycloakM2mEntitlementProjectionPort.Failure;
import com.sixpay.security.infrastructure.authentication.machine.M2mJwtAuthenticationFilter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.core.context.SecurityContextHolder;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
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
                // Persistence test: no live Keycloak administrative integration.
                "sixpay.administration.keycloak.enabled=false",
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

    // C.4: actual transactional Security + actual Administration HTTP adapter.
    // JWT decoding alone is simulated: this is not a cryptographic or live Keycloak proof.
    private M2mJwtAuthenticationFilter strictFilter(String client) {
        JwtDecoder decoder = mock(JwtDecoder.class);
        when(decoder.decode("fixture-same-token")).thenReturn(Jwt.withTokenValue("fixture-same-token")
                .header("alg", "RS256").subject("fixture-service-account")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300))
                .claim("azp", client).claim("scope", READ).audience(List.of("sixpay-api")).build());
        return new M2mJwtAuthenticationFilter(decoder, authorization);
    }

    private void checkRead(M2mJwtAuthenticationFilter filter, int expected) throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/payments/PAY-01ARZ3NDEKTSV4RRFFQ69G5FAV");
        request.addHeader("Authorization", "Bearer fixture-same-token");
        var response = new MockHttpServletResponse();
        var reached = new AtomicBoolean();
        try {
            filter.doFilter(request, response, (r, s) -> reached.set(true));
            assertThat(response.getStatus()).isEqualTo(expected);
            assertThat(reached.get()).isEqualTo(expected == 200);
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        } finally { SecurityContextHolder.clearContext(); }
    }

    @Test void integratedProjectionReplayWithdrawalAndSameToken() throws Exception {
        String client = activeMachine();
        String other = activeMachine();
        var filter = strictFilter(client);
        try (var remote = new M2mEntitlementHttpFixture(client)) {
            var service = new PartnerM2mEntitlementProjectionService(entitlements, (id, expected, desired) -> {
                assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                assertThat(entitlements.get(id).projectionStatus()).isEqualTo("PENDING");
                assertThat(authorization.isAuthorized(id, READ)).isFalse();
                return remote.adapter.replace(id, expected, desired);
            });
            checkRead(filter, 403);
            var grant = command(0, "c4-grant", READ);
            var result = service.replace(client, grant);
            assertThat(result.projectionStatus()).isEqualTo("CONFIRMED");
            assertThat(result.version()).isEqualTo(1);
            assertThat(result.effectiveScopes()).containsExactly(READ);
            assertThat(remote.assigned).containsExactly(READ);
            assertThat(remote.writes).containsExactly("PUT " + READ);
            assertThat(auditCount(client, "c4-grant")).isEqualTo(3);
            checkRead(filter, 200); // filter-chain sentinel only, not a Payment HTTP response
            checkRead(strictFilter(other), 403);
            assertThat(service.replace(client, grant)).isEqualTo(result);
            assertThrows(M2mEntitlementConflictException.class,
                    () -> service.replace(client, command(0, "c4-grant", INITIATE)));
            assertThat(remote.writes).containsExactly("PUT " + READ);
            var replacement = service.replace(client, command(1, "c4-replace", INITIATE));
            assertThat(replacement.effectiveScopes()).containsExactly(INITIATE);
            assertThat(remote.writes).containsExactly("PUT " + READ, "DELETE " + READ, "PUT " + INITIATE);
            assertThat(remote.assigned).containsExactly(INITIATE);
            checkRead(filter, 403);
            assertThat(service.replace(client, grant)).isEqualTo(result);
            assertThat(entitlements.get(client).version()).isEqualTo(2);
            assertThat(remote.writes).hasSize(3);
            assertThat(auditCount(client, "c4-grant")).isEqualTo(3);
            var empty = service.replace(client, command(2, "c4-withdraw"));
            assertThat(empty.effectiveScopes()).isEmpty();
            assertThat(remote.assigned).isEmpty();
            assertThat(remote.writes).hasSize(4);
            assertThat(remote.adapter.isAudienceCompliant(client)).isTrue();
        }
    }

    @Test void integratedUnknownAfterRemoteMutationNeverReplays() throws Exception {
        String client = activeMachine();
        try (var remote = new M2mEntitlementHttpFixture(client)) {
            var service = new PartnerM2mEntitlementProjectionService(entitlements, remote.adapter);
            remote.mutationStatus = 503;
            var cmd = command(0, "c4-unknown", READ);
            assertThat(assertThrows(ProjectionException.class, () -> service.replace(client, cmd)).failure()).isEqualTo(Failure.UNKNOWN);
            assertThat(remote.assigned).containsExactly(READ); // provider applied, response failed
            assertThat(entitlements.get(client).projectionStatus()).isEqualTo("UNKNOWN");
            assertThat(entitlements.get(client).effectiveScopes()).isEmpty();
            checkRead(strictFilter(client), 403);
            assertThat(auditCount(client, "c4-unknown")).isEqualTo(2);
            assertThrows(ProjectionException.class, () -> service.replace(client, cmd));
            assertThrows(M2mEntitlementConflictException.class, () -> service.replace(client, command(1, "c4-new", READ)));
            assertThat(remote.writes).containsExactly("PUT " + READ);
        }
    }

    @Test void integratedDriftNeverRepairsUnexpectedAssociation() throws Exception {
        String client = activeMachine();
        try (var remote = new M2mEntitlementHttpFixture(client)) {
            remote.assigned.add(INITIATE);
            var service = new PartnerM2mEntitlementProjectionService(entitlements, remote.adapter);
            assertThat(assertThrows(ProjectionException.class, () -> service.replace(client, command(0, "c4-drift", READ))).failure()).isEqualTo(Failure.DRIFT);
            assertThat(entitlements.get(client).projectionStatus()).isEqualTo("DRIFT");
            assertThat(remote.writes).isEmpty();
            assertThat(remote.assigned).containsExactly(INITIATE);
            checkRead(strictFilter(client), 403);
        }
    }

    @Test void integratedRevocationBetweenReadbackAndConfirmationDeniesGrant() throws Exception {
        String client = activeMachine();
        try (var remote = new M2mEntitlementHttpFixture(client)) {
            // Deterministic interleaving at the provider boundary, not a D12 concurrency proof.
            var service = new PartnerM2mEntitlementProjectionService(entitlements, (id, expected, desired) -> {
                var verified = remote.adapter.replace(id, expected, desired);
                identities.emergencyRevoke(id, PARTNER, "c4-emergency");
                return verified;
            });
            assertThat(assertThrows(ProjectionException.class, () -> service.replace(client, command(0, "c4-revoked", READ))).failure()).isEqualTo(Failure.UNKNOWN);
            assertThat(remote.assigned).containsExactly(READ);
            assertThat(entitlements.get(client).projectionStatus()).isEqualTo("UNKNOWN");
            assertThat(entitlements.get(client).effectiveScopes()).isEmpty();
            checkRead(strictFilter(client), 403);
            assertThat(remote.writes).hasSize(1);
        }
    }

    @Test void integratedAuditFailureAfterProviderSuccessLeavesDurablePending() throws Exception {
        String client = activeMachine();
        try (var remote = new M2mEntitlementHttpFixture(client)) {
            var service = new PartnerM2mEntitlementProjectionService(entitlements, (id, expected, desired) -> {
                var verified = remote.adapter.replace(id, expected, desired);
                doThrow(new IllegalStateException("synthetic audit failure")).when(audit).record(any());
                return verified;
            });
            var cmd = command(0, "c4-audit-failure", READ);
            assertThat(assertThrows(ProjectionException.class, () -> service.replace(client, cmd)).failure()).isEqualTo(Failure.UNKNOWN);
            assertThat(remote.assigned).containsExactly(READ);
            assertThat(entitlements.get(client).projectionStatus()).isEqualTo("PENDING");
            assertThat(entitlements.get(client).effectiveScopes()).isEmpty();
            assertThat(auditCount(client, "c4-audit-failure")).isEqualTo(1);
            checkRead(strictFilter(client), 403);
            assertThrows(ProjectionException.class, () -> service.replace(client, cmd));
            assertThat(remote.writes).containsExactly("PUT " + READ);
        }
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
