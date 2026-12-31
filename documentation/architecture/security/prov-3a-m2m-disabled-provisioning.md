# PROV-3A — Disabled-only centralized M2M provisioning

Status: proposed local implementation at `1ff8f69f2183b792d12c76160a13c9b1bbc7811c`.
This increment introduces an **in-process** Administration application use case. It does **not**
create a REST API, alter the contract registry, provision credentials, enable a client,
or grant Payment permissions. This file is not production security approval.

## Existing public surfaces

- Administration `KeycloakM2mClientAdministrationPort`: `createDisabled`, `findExact`.
- Security `PartnerMachineIdentityManagementUseCase`: `createDisabled`, `findAdministrative`.
- Administration `PartnerProvisioningEligibilityPort`: active Partner preflight;
  Bootstrap adapts Security `PartnerEligibilityPort` without importing its
  internal output port into the Administration business module.
- Security `CurrentUserProvider`: `ROLE_ADMIN` before any remote mutation.
- Bootstrap wires these interfaces only when `sixpay.administration.keycloak.enabled=true`.
- M2M JWT filter uses `azp` as `machineSubject`; hence `clientId == machineSubject` here.

## Sequence

1. Require authenticated ADMIN and validate all inputs.
2. Check Partner active, existing machine link conflict and absence of active association.
3. Invoke Keycloak createDisabled (which handles existing managed disabled clients and
   uncertain POST outcomes without blind retries).
4. Invoke Security createDisabled (owns active Partner check, link audit and transactional semantics).
5. Read after write: require Keycloak disabled and Security disabled bound to the same Partner.

There is no distributed transaction. If Security rejects a request after Keycloak has created
its client, the Keycloak client remains disabled, and a future trusted invocation may
reconcile by exact lookup. A failure after provider mutation is not proof of rollback.

No endpoint or scheduled reconciliation is introduced. Effective scopes, external Keycloak
permissions, secret lifecycle and mTLS remain separate deployment gates.

## Tests and validation

Tests cover happy path, non-ADMIN, inactive Partner, conflicting/enabled link, unknown
Keycloak outcome, downstream audit failure and unexpected enabled Keycloak result.
Provider integration tests, concurrency, crash recovery and runtime Keycloak verification
are still required. No tests or gates were executed by the local patch generator.
