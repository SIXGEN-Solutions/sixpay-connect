#!/usr/bin/env python3
"""SIXPAY CONNECT PROV-1A hardening — append-only local test patcher.

Source revision: a73153ecccf9f0b232d6f9212acc0b126b915582
Default is dry-run. No Git commands, network operations, build/test execution,
branch operations, commits, pushes, or PRs.
"""
from __future__ import annotations

import argparse
from pathlib import Path
import sys

BASE = 'a73153ecccf9f0b232d6f9212acc0b126b915582'
TEST_PATH = 'backend/bootstrap/src/test/java/com/sixpay/bootstrap/integration/persistence/PartnerMachineIdentityHardeningIT.java'
UNIT_PATH = 'backend/security/src/test/java/com/sixpay/security/application/service/PartnerMachineIdentityHardeningTest.java'
DOC_PATH = 'documentation/architecture/PROV1A_HARDENING_VALIDATION.md'

FILES = {
TEST_PATH: r'''package com.sixpay.bootstrap.integration.persistence;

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
''',
UNIT_PATH: r'''package com.sixpay.security.application.service;

import com.sixpay.security.application.exception.PartnerMachineIdentityNotFoundException;
import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.output.PartnerMachineIdentityManagementPort;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.domain.administration.SecurityAuditEventType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Additional focused service checks; real transaction proofs are in bootstrap IT. */
class PartnerMachineIdentityHardeningTest {
    private final PartnerMachineIdentityManagementPort port = mock(PartnerMachineIdentityManagementPort.class);
    private final SecurityAuditPort audit = mock(SecurityAuditPort.class);
    private final PartnerMachineIdentityMutationService service = new PartnerMachineIdentityMutationService(port, audit);

    @Test
    void missingLinkCannotBeDisabledAndDoesNotProduceSuccessAudit() {
        when(port.findForUpdate("unknown-machine")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.disable("unknown-machine", "admin", "corr-missing"))
                .isInstanceOf(PartnerMachineIdentityNotFoundException.class);
        verify(port, never()).disable(any());
        verifyNoInteractions(audit);
    }

    @Test
    void mutationPropagatesAuditWriteFailure() {
        var created = view("machine-fail", "PARTNER", false);
        when(port.insertDisabled("machine-fail", "PARTNER")).thenReturn(created);
        doThrow(new IllegalStateException("simulated audit failure")).when(audit).record(any());
        assertThatThrownBy(() -> service.createDisabled("machine-fail", "PARTNER", "admin", "corr-fail"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("simulated audit failure");
        verify(port).insertDisabled("machine-fail", "PARTNER");
    }

    @Test
    void disablingEnabledAssociationEmitsExactTargetAndCorrelation() {
        when(port.findForUpdate("machine-live")).thenReturn(Optional.of(view("machine-live", "PARTNER", true)));
        when(port.disable("machine-live")).thenReturn(view("machine-live", "PARTNER", false));
        service.disable("machine-live", "admin", "corr-disable");
        var capture = org.mockito.ArgumentCaptor.forClass(com.sixpay.security.domain.administration.SecurityAuditEvent.class);
        verify(audit).record(capture.capture());
        assertThat(capture.getValue().eventType()).isEqualTo(SecurityAuditEventType.M2M_LINK_DISABLED);
        assertThat(capture.getValue().machineSubject()).isEqualTo("machine-live");
        assertThat(capture.getValue().partnerIdentifier()).isEqualTo("PARTNER");
        assertThat(capture.getValue().correlationId()).isEqualTo("corr-disable");
    }

    private static PartnerMachineIdentityAdministrationView view(String subject, String partner, boolean enabled) {
        return new PartnerMachineIdentityAdministrationView(
                UUID.randomUUID(), subject, partner, enabled, Instant.EPOCH, Instant.EPOCH);
    }
}
''',
DOC_PATH: r'''# PROV-1A-HARDENING — Plan de validation

## Révision et périmètre

- Révision source vérifiée : `a73153ecccf9f0b232d6f9212acc0b126b915582`.
- Propriétaire métier de la liaison : `security`.
- Composition intermodules : `bootstrap`.
- Aucun nouveau contrat, endpoint, rôle, permission, table ou migration.
- `V700` et `V701` demeurent inchangées.

## Couverture introduite

- `PartnerMachineIdentityHardeningTest` : cas unitaires d'échec et précision de l'audit.
- `PartnerMachineIdentityHardeningIT` : PostgreSQL réel via Testcontainers, migrations de l'assemblage Bootstrap, création désactivée, idempotence, conflit, rejet durable, partenaire inactif, désactivation sans effet, concurrence et immutabilité des événements d'audit.

**Limites :** Le test unitaire d'échec d'audit vérifie la propagation d'exception, pas à lui seul le rollback transactionnel réel. Les tests PostgreSQL ci-dessus n'injectent pas encore de panne du repository d'audit pendant une mutation. Un scénario de rollback applicatif avec défaillance d'audit réellement injectée reste une exigence de clôture à confirmer par une validation dédiée. Les tests ne valident pas le parcours HTTP futur ni l'intégration Keycloak PROV-2.

## Commandes manuelles (non exécutées par ce livrable)

Depuis `backend/`, sous PowerShell :

```powershell
mvn -pl security -am "-Dtest=PartnerMachineIdentityHardeningTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -pl bootstrap -am -Pfull-tests "-Dit.test=PartnerMachineIdentityHardeningIT" "-Dfailsafe.failIfNoSpecifiedTests=false" verify
mvn -pl security -am test
mvn -pl bootstrap -am -Pfull-tests verify
mvn -Pfull-tests verify
```

Depuis la racine du repository, exécuter également les scripts de validation applicables conformément à `documentation/architecture/TESTS_AND_GATES.md`, et :

```powershell
git diff --check
git status --short
```

Le lancement du test d'intégration nécessite Docker opérationnel. `@Testcontainers(disabledWithoutDocker = true)` peut le **désactiver** si Docker est absent : vérifier impérativement le compteur de tests et l'absence de `skipped` avant de considérer sa preuve acquise.

## Statut

Tests **proposés uniquement**. Aucun résultat Maven, PostgreSQL, Docker ou CI n'est déclaré comme validé par ce document. Toute anomalie réelle révélée par ces tests demande une analyse ciblée et une autorisation avant correction de sécurité, schéma ou migration.
'''
}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repo', default='.', help='repository root')
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--dry-run', action='store_true', help='preview only (default)')
    mode.add_argument('--apply', action='store_true', help='create exactly the listed files')
    args = parser.parse_args()
    repo = Path(args.repo).expanduser().resolve()
    if not repo.is_dir():
        parser.error('repository directory does not exist')
    for essential in ('README.md', '.gitignore', 'backend/pom.xml',
                      'backend/security/src/main/resources/db/migration/V701__security_m2m_link_audit.sql',
                      'backend/bootstrap/pom.xml'):
        if not (repo / essential).is_file():
            print(f'ABORTED: missing expected baseline file: {essential}', file=sys.stderr)
            return 2
    print(f'PROV-1A-HARDENING source GitHub SHA: {BASE}')
    print(f'Mode: {"APPLY" if args.apply else "DRY-RUN"}; {len(FILES)} ADD only; no Git operations')
    conflicts = [name for name in FILES if (repo / name).exists()]
    for name in FILES:
        print(f'ADD {name}' + ('  [ALREADY EXISTS: REFUSE]' if name in conflicts else ''))
    if conflicts:
        print('ABORTED: refusing to overwrite existing files.', file=sys.stderr)
        return 2
    if not args.apply:
        print('DRY-RUN completed: no files written.')
        return 0
    # Preflight all paths before the first write.
    for name in FILES:
        target = repo / name
        if not target.resolve().is_relative_to(repo):
            print(f'ABORTED: unsafe path {name}', file=sys.stderr)
            return 2
    for name, content in FILES.items():
        target = repo / name
        target.parent.mkdir(parents=True, exist_ok=True)
        # Exclusive creation; never overwrite pre-existing user content.
        with target.open('x', encoding='utf-8', newline='\n') as stream:
            stream.write(content.lstrip('\n'))
    print('APPLIED: 3 new files; no existing file modified. Run gates manually.')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
