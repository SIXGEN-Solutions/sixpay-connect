#!/usr/bin/env python3
'''PROV-3B local additive test patch. Dry run by default. No Git or Maven calls.'''
import argparse
import difflib
import sys
from pathlib import Path

FILES = {
'backend/administration/src/test/java/com/sixpay/administration/infrastructure/keycloak/KeycloakM2mClientAdministrationHttpTest.java': r'''package com.sixpay.administration.infrastructure.keycloak;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class KeycloakM2mClientAdministrationHttpTest {
    private static final String CLIENT = "test-machine-1";
    private static final String UUID = "01234567-89ab-cdef-0123-456789abcdef";
    private HttpServer server;
    private KeycloakM2mClientAdministrationAdapter adapter;
    private final AtomicInteger posts = new AtomicInteger();
    private final AtomicInteger puts = new AtomicInteger();
    private volatile boolean exists;
    private volatile boolean enabled;
    private volatile boolean managed = true;
    private volatile int createStatus = 201;
    private volatile boolean persistCreate = true;
    private volatile int lookupStatus = 200;
    private volatile String postedBody;

    @BeforeEach void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/realms/sandbox/protocol/openid-connect/token",
                e -> reply(e, 200, "{\"access_token\":\"local-test-token\"}"));
        server.createContext("/admin/realms/sandbox/clients", this::clients);
        server.start();
        URI uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        adapter = new KeycloakM2mClientAdministrationAdapter(
                new KeycloakM2mAdminSettings(uri, "sandbox", "sandbox-admin", "local-only-secret"));
    }

    @AfterEach void teardown() {
        if (server != null) server.stop(0);
    }

    private void clients(HttpExchange e) throws IOException {
        String method = e.getRequestMethod();
        String path = e.getRequestURI().getPath();
        if ("GET".equals(method)) {
            if (lookupStatus != 200) {
                reply(e, lookupStatus, "{\"error\":\"stubbed\"}");
            } else if (e.getRequestURI().getRawQuery() != null
                    && e.getRequestURI().getRawQuery().contains("clientId=" + CLIENT)) {
                reply(e, 200, exists ? "[" + clientJson() + "]" : "[]");
            } else {
                reply(e, 200, "[]");
            }
        } else if ("POST".equals(method) && path.endsWith("/clients")) {
            posts.incrementAndGet();
            postedBody = new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (persistCreate && (createStatus == 201 || createStatus == 409 || createStatus >= 500)) {
                exists = true;
                enabled = false;
                managed = true;
            }
            reply(e, createStatus, "");
        } else if ("PUT".equals(method) && path.endsWith("/" + UUID)) {
            puts.incrementAndGet();
            String body = new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (body.contains("\"enabled\":false")) enabled = false;
            reply(e, 204, "");
        } else {
            reply(e, 404, "");
        }
    }

    private String clientJson() {
        return "{\"id\":\"" + UUID + "\",\"clientId\":\"" + CLIENT
                + "\",\"enabled\":" + enabled + ",\"attributes\":{\""
                + (managed ? "sixpay.prov2.managed" : "other.marker") + "\":\"true\"}}";
    }

    private static void reply(HttpExchange e, int code, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        try {
            if (bytes.length == 0) {
                e.sendResponseHeaders(code, -1);
            } else {
                e.getResponseHeaders().set("Content-Type", "application/json");
                e.sendResponseHeaders(code, bytes.length);
                e.getResponseBody().write(bytes);
            }
        } finally {
            e.close();
        }
    }

    private KeycloakM2mAdminException.Category category(Runnable action) {
        return assertThrows(KeycloakM2mAdminException.class, action::run).category();
    }

    @Test void createsDisabledWithRestrictedConfiguration() {
        var v = adapter.createDisabled(CLIENT);
        assertFalse(v.enabled());
        assertEquals(1, posts.get());
        assertTrue(postedBody.contains("\"enabled\":false"));
        assertTrue(postedBody.contains("\"fullScopeAllowed\":false"));
        assertTrue(postedBody.contains("\"defaultClientScopes\":[]"));
        assertFalse(postedBody.contains("payment.initiate"));
    }

    @Test void existingManagedDisabledIsReused() {
        exists = true;
        assertFalse(adapter.createDisabled(CLIENT).enabled());
        assertEquals(0, posts.get());
    }

    @Test void existingUnmanagedIsRejected() {
        exists = true;
        managed = false;
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT,
                category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(0, posts.get());
    }

    @Test void existingEnabledIsRejected() {
        exists = true;
        enabled = true;
        assertEquals(KeycloakM2mAdminException.Category.CONFLICT,
                category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(0, posts.get());
    }

    @Test void provider403FailsClosed() {
        createStatus = 403;
        persistCreate = false;
        assertEquals(KeycloakM2mAdminException.Category.FORBIDDEN,
                category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(1, posts.get());
    }

    @Test void server503AfterWriteIsReconciledWithoutDuplicatePost() {
        createStatus = 503;
        assertFalse(adapter.createDisabled(CLIENT).enabled());
        assertEquals(1, posts.get());
    }

    @Test void server503WithoutWriteReturnsUnknownOutcome() {
        createStatus = 503;
        persistCreate = false;
        assertEquals(KeycloakM2mAdminException.Category.UNKNOWN_OUTCOME,
                category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(1, posts.get());
    }

    @Test void conflict409IsReconciled() {
        createStatus = 409;
        assertFalse(adapter.createDisabled(CLIENT).enabled());
        assertEquals(1, posts.get());
    }

    @Test void lookup401PreventsWrite() {
        lookupStatus = 401;
        assertEquals(KeycloakM2mAdminException.Category.UNAUTHORIZED,
                category(() -> adapter.createDisabled(CLIENT)));
        assertEquals(0, posts.get());
    }

    @Test void managedClientCanBeDisabled() {
        exists = true;
        enabled = true;
        assertFalse(adapter.disable(CLIENT).enabled());
        assertEquals(1, puts.get());
    }

    @Test void unmanagedClientCannotBeDisabled() {
        exists = true;
        enabled = true;
        managed = false;
        assertEquals(KeycloakM2mAdminException.Category.FORBIDDEN,
                category(() -> adapter.disable(CLIENT)));
        assertEquals(0, puts.get());
    }
}
''',
'backend/administration/src/test/java/com/sixpay/administration/application/service/PartnerM2mProvisioningRecoveryTest.java': r'''package com.sixpay.administration.application.service;

import com.sixpay.administration.application.model.KeycloakM2mClientView;
import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import com.sixpay.administration.application.port.output.PartnerProvisioningEligibilityPort;
import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PartnerM2mProvisioningRecoveryTest {
    private KeycloakM2mClientAdministrationPort keycloak;
    private PartnerMachineIdentityManagementUseCase identities;
    private PartnerProvisioningEligibilityPort partners;
    private PartnerM2mProvisioningService service;
    private AtomicBoolean keycloakExists;
    private AtomicBoolean linkExists;

    @BeforeEach void setup() {
        keycloakExists = new AtomicBoolean();
        linkExists = new AtomicBoolean();
        keycloak = mock(KeycloakM2mClientAdministrationPort.class);
        identities = mock(PartnerMachineIdentityManagementUseCase.class);
        partners = mock(PartnerProvisioningEligibilityPort.class);
        CurrentUserProvider users = mock(CurrentUserProvider.class);
        when(users.requireCurrentUser()).thenReturn(
                new AuthenticatedUser("admin-subject", "admin", Set.of("ROLE_ADMIN")));
        when(partners.isActivePartner("PARTNER-1")).thenReturn(true);
        when(keycloak.createDisabled("machine-1")).thenAnswer(invocation -> {
            keycloakExists.set(true);
            return new KeycloakM2mClientView("machine-1", false);
        });
        when(keycloak.findExact("machine-1")).thenAnswer(invocation ->
                keycloakExists.get() ? Optional.of(new KeycloakM2mClientView("machine-1", false))
                        : Optional.empty());
        when(identities.findAdministrative("machine-1")).thenAnswer(invocation ->
                linkExists.get() ? Optional.of(link()) : Optional.empty());
        when(identities.createDisabled("machine-1", "PARTNER-1", "corr-1")).thenAnswer(invocation -> {
            linkExists.set(true);
            return link();
        });
        service = new PartnerM2mProvisioningService(keycloak, identities, partners, users);
    }

    private static PartnerMachineIdentityAdministrationView link() {
        return new PartnerMachineIdentityAdministrationView(
                UUID.randomUUID(), "machine-1", "PARTNER-1", false, null, null);
    }

    @Test void retryAfterFailureBetweenProviderAndSecurityConvergesDisabled() {
        doAnswer(invocation -> { throw new IllegalStateException("simulated audit failure"); })
                .doAnswer(invocation -> { linkExists.set(true); return link(); })
                .when(identities).createDisabled("machine-1", "PARTNER-1", "corr-1");
        assertThrows(IllegalStateException.class,
                () -> service.provisionDisabled("machine-1", "PARTNER-1", "corr-1"));
        assertTrue(keycloakExists.get());
        assertFalse(linkExists.get());

        var recovered = service.provisionDisabled("machine-1", "PARTNER-1", "corr-1");
        assertFalse(recovered.keycloakEnabled());
        assertFalse(recovered.machineAssociationEnabled());
        assertTrue(linkExists.get());
        verify(keycloak, times(2)).createDisabled("machine-1");
        // The real provider adapter ensures that re-invocation does not blindly duplicate POST.
    }

    @Test void repeatedCommandRemainsDisabled() {
        service.provisionDisabled("machine-1", "PARTNER-1", "corr-1");
        service.provisionDisabled("machine-1", "PARTNER-1", "corr-1");
        assertTrue(linkExists.get());
        verify(keycloak, never()).disable("machine-1");
    }

    @Test void conflictAfterSuccessCannotReassignPartner() {
        service.provisionDisabled("machine-1", "PARTNER-1", "corr-1");
        when(partners.isActivePartner("PARTNER-2")).thenReturn(true);
        assertThrows(IllegalStateException.class,
                () -> service.provisionDisabled("machine-1", "PARTNER-2", "corr-2"));
        verify(keycloak, times(1)).createDisabled("machine-1");
        verify(identities, never()).createDisabled("machine-1", "PARTNER-2", "corr-2");
    }
}
''',
'documentation/architecture/security/prov-3b-validation-resilience.md': r'''# PROV-3B — Validation de resilience du provisionnement M2M

Reference GitHub: `feat/repository-baseline-consolidation-cucumber` at
`1d0967a4e8c5a45b6a3f8e9f368a1fe37238d964`.

## Perimetre
Increment **test-only** : aucune migration, aucun endpoint, aucune permission,
aucune modification de contrat ni changement de logique de production.

Les responsabilites existantes sont conservees :
- Administration : orchestration et adaptateur HTTP Keycloak.
- Security : association machine–partenaire, autorisation ADMIN et audit.
- Bootstrap : composition uniquement.
- Keycloak : systeme de reference pour les clients OAuth2.

## Preuves automatisables fournies
- `KeycloakM2mClientAdministrationHttpTest` utilise un serveur HTTP local JDK
  pour exercer le vrai adaptateur RestClient ; **ce n'est pas un vrai Keycloak**.
- Cas : creation desactivee, client gere existant, conflit client etranger,
  statut 401/403, reconciliation 409/503, absence de POST aveugle,
  desactivation d'un client gere, refus d'un client non gere.
- `PartnerM2mProvisioningRecoveryTest` utilise des mocks Java pour valider la
  reexecution apres echec partiel, l'idempotence logique et le conflit Partner.
  **Ce n'est pas une preuve PostgreSQL**.

## Validation manuelle distincte avec vraies dependances
Executer uniquement dans les environnements jetables approuves :
1. Keycloak 26.8.1 en realm de test dedie, compte admin isole, secrets hors Git.
2. PostgreSQL jetable avec migrations existantes et audit Security.
3. Invocation de l'usage interne `PartnerM2mProvisioningUseCase` par un harness
   de test autorise ; aucune API publique PROV-3B n'est ajoutee.
4. Confirmer `clientId == JWT.azp == machineSubject`, les deux entites disabled,
   et la correspondance stricte du `partnerIdentifier`.
5. Reexecuter la commande : aucun doublon provider/DB, aucun changement Partner.
6. Simuler l'echec d'audit apres creation Keycloak : etat provider disabled,
   association absente, reprise par lecture sans blind POST.
7. Verifier les scopes et mappers herites, l'isolement inter-realm, les refus
   des non-admins et l'absence d'activation Payment.
8. Verifier journaux et audits sans jeton ni secret.

## Hors scope et decisions restantes
Le job de reconciliation durable, la persistance de checkpoints, les nouveaux
contrats, la rotation de secrets et l'activation restent a approuver.
Le marqueur Keycloak n'est pas une preuve cryptographique d'appartenance.
Le droit `manage-clients` dans un realm exige une acceptation IAM distincte.

## Gates a executer localement
Depuis `backend` :
```
mvn -pl administration -am "-Dtest=KeycloakM2mClientAdministrationHttpTest,PartnerM2mProvisioningRecoveryTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -pl administration,bootstrap -am test
mvn verify
```
Depuis la racine :
```
py scripts/verify_repository_hygiene.py
py scripts/verify_documentation_contract_references.py
py scripts/verify_baseline.py
git diff --check
git status --short
```
Aucun gate ou test n'est execute par le script.
'''
}

REQUIRED = {
  'AGENTS.md': 'SIXPAY CONNECT',
  'MASTER_PROMPT_INPUT_MANIFEST.yaml': 'contextSelection:',
  'backend/administration/src/main/java/com/sixpay/administration/application/service/PartnerM2mProvisioningService.java': 'PartnerM2mProvisioningService',
  'backend/administration/src/main/java/com/sixpay/administration/infrastructure/keycloak/KeycloakM2mClientAdministrationAdapter.java': 'UNKNOWN_OUTCOME',
  'backend/administration/src/main/java/com/sixpay/administration/application/port/output/PartnerProvisioningEligibilityPort.java': 'PartnerProvisioningEligibilityPort',
}

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repo', default='.', help='Repository root')
    g = parser.add_mutually_exclusive_group()
    g.add_argument('--dry-run', action='store_true', help='Preview only (default)')
    g.add_argument('--apply', action='store_true', help='Write additions locally')
    a = parser.parse_args()
    repo = Path(a.repo).expanduser().resolve()
    for name, marker in REQUIRED.items():
        path = repo / name
        if not path.is_file() or marker not in path.read_text(encoding='utf-8'):
            raise ValueError('Baseline missing/incompatible: ' + name)
    for name in FILES:
        path = repo / name
        if path.exists():
            raise ValueError('Refusing to overwrite existing file: ' + name)
        if not path.resolve().is_relative_to(repo):
            raise ValueError('Unsafe path: ' + name)
    for name, content in FILES.items():
        print(f'ADD {name} ({len(content.splitlines())} lines)')
        if not a.apply:
            sys.stdout.writelines(difflib.unified_diff([], content.splitlines(keepends=True),
                                    fromfile='/dev/null', tofile='b/' + name))
    if not a.apply:
        print('DRY_RUN — no files modified; no Git, worktree checks, gates or external calls')
        return
    for name, content in FILES.items():
        dest = repo / name
        dest.parent.mkdir(parents=True, exist_ok=True)
        with dest.open('x', encoding='utf-8', newline='\n') as f:
            f.write(content)
        print('WRITTEN', name)
    print('LOCAL_ONLY — no Git, worktree checks, gates or external calls')

if __name__ == '__main__':
    try:
        main()
    except (OSError, ValueError) as exc:
        print('BLOCKED:', exc, file=sys.stderr)
        sys.exit(2)
