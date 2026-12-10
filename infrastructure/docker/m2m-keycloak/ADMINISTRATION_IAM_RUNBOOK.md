# Local M2M administration service account

Scope: Keycloak 26.8.1, isolated `sixpay-m2m-local` laboratory only. The existing realm import remains a demonstration fixture, not a privileged-account bootstrap. No production authorization. The Administration outbound contract and registry retain their authority.

## Initial setup (explicit IAM operator action)

Use a dedicated authorized IAM operator session. Do not recreate an existing client, overwrite a realm or reset a volume. If the client already exists, inspect and reconcile it through the authorized operator procedure. Preserve all existing managed client identities and audit evidence.

1. In the dedicated realm, create OpenID Connect client `sixpay-m2m-admin` only if absent. Enable client authentication and service accounts. Disable authorization services, Standard flow, implicit flow, direct access grants, token exchange, JWT authorization grant, device authorization and CIBA. Leave redirect URIs and web origins empty.
2. In Service account roles, assign `realm-management/manage-clients`, `query-clients`, `view-clients`. Do not assign realm-admin or general user/realm management. Review inherited roles; do not change global default roles as part of this procedure.
3. In Client scopes > Setup, remove all default and optional scope associations for this dedicated account only, including `offline_access`. Retain the dedicated scope. Never delete realm-wide scopes.
4. In the dedicated scope > Scope, set Full scope allowed to Off and explicitly map only the three realm-management roles above. Inspect inherited mappings as well. No dedicated protocol mapper is needed for the validated local configuration. Do not add Payment scopes or audience mappers to this administrative client.
5. Obtain the client secret through the authorized IAM interface. Supply it through the existing externalized backend settings (`sixpay.administration.keycloak.admin-client-id`, `.admin-client-secret`, `.realm`, `.base-url`). Never commit a secret or expose raw provider representations, tokens or credentials in terminal output, screenshots, audit or support chat.
6. Restart the backend after credential adoption. Run the read-only verifier from this directory in an interactive terminal:

```powershell
py verify_admin_hardening.py
```

The verifier uses loopback only, no proxy or redirects, and masks input. It performs token requests and GET operations only; it prints checks, not bodies. Exit 0 = all implemented checks passed; 1 = failed check; 2 = communication/representation blocker or invalid invocation. It does not inspect the entire realm, prove inter-realm isolation, or validate mutations. A fresh token must be used for each configuration change.

7. Use a fresh disposable client through Angular to provision disabled, activate, grant payment.read and payment.initiate, remove payment.read, revoke and verify Keycloak, PostgreSQL, D12 and Security audit. Stop on uncertain results; no blind retries, forced SQL status changes or recreation of missing managed clients.

## Secret rotation and incident response

The local account was observed with a seven-day current-secret lifetime and a one-hour overlap after rotation; these are observations, not new global policy. Confirm actual policy before use. Schedule renewal before expiry. Regenerate once, adopt the new value securely, restart and prove backend access, invalidate the rotated secret, then prove the new secret succeeds and old secret fails. Existing JWTs may remain valid until expiry. Do not share the raw GET client response; it may contain the client secret. If exposed, treat it as compromised and rotate again. Never use a production credential in this laboratory.

## Recorded local validation

On December 7, 2026 (December 8 UTC), the operator confirmed rotation and rejection of the two previously exposed secrets, removal of Standard flow and offline_access, restriction to three explicit role scope mappings, HTTP 200 client lookup and HTTP 403 users lookup, and rejection of offline_access with invalid_scope. A fresh client `sixpay-m2m-hf1-validation-01` completed provisioning, activation, grant, withdrawal and revocation; Keycloak disable was confirmed by the operator. SQL evidence showed policy version 2 CONFIRMED, desired/effective payment.initiate, disabled/revoked Security link, durable revocation barrier, five COMPLETED D12 operations and nine audit events. This is local evidence, not production signoff. The verifier added here has not yet run against that realm.

## Remaining risks

`manage-clients` is realm-wide and can expose privileged client representations; role scope mappings do not enforce the SIXPAY managed marker in Keycloak. Production IAM approval, least-privilege evaluation, inter-realm tests, secret lifecycle and persistent Keycloak storage/backup remain open. The three historical unresolved revocations must be preserved for controlled reconciliation. The existing disposable Compose stack has no persistent database; never recreate it merely to apply this runbook to a live laboratory.

Reference: https://www.keycloak.org/docs-api/26.8.1/rest-api/ (operator verification only; no change to the SIXPAY provider contract).


## Independent evidence required for emergency revocation reconciliation

The strict Administration proof path is not an operational reconciliation API.
Before an independent corroboration source can be qualified, a distinct
existing authorized IAM operator must establish the actual instance and realm,
current effective permissions/visibility of the runtime service account over
the target client population, and exclusion of concurrent external IAM changes.
The existing `verify_admin_hardening.py` is useful as a fresh preliminary check,
but does not establish target-population visibility or independent provenance.
A successful self lookup or an empty target response is insufficient.

Use only already authorized read access in the isolated lab. Compare the exact
clientId observation from independent authorized IAM access with the runtime
account's exact lookup. If present, require one managed client, explicit boolean
false and the same UUID in the direct read; verify that UUID against independent
historical ownership evidence, not only against the current representation.
If absent, confirm independently that the target population is visible and the
exact target really is absent. If the independent evidence is missing, filtered,
ambiguous, contradictory, stale, or historical ownership cannot be confirmed for
a present client, refuse. Do not recreate, disable, repair or otherwise mutate
clients, roles or realm configuration to obtain proof.

Retain only non-secret evidence and its reference, bound to the exact execution,
origin, realm, admin client, target and D12 claim; never raw responses, bearer
tokens, secret values or credentials. The current port deliberately cannot
consume a pasted report, arbitrary evidence UUID or checkbox as proof. Its
trusted runtime source is not implemented yet; do not turn diagnostic reports
into runtime approval. The three historical incidents remain untouched. No
production signoff.

## V3.03D.3A.1 — Independent evidence qualification preparation

The project owner approved D3-D01–D3-D08 design orientations only. Do not create
accounts, grant roles, rotate credentials, change network rules, stop services,
modify clients or enable maintenance under this documentation approval alone.
Obtain separate operational authorization for each required change. Preserve
existing realm storage, historical clients and audit; no volume reset.

### D3B.1 — Read-only IAM qualification plan

1. Record actual Keycloak version, origin, realm identity and the approved runtime
   identity; verify the independent operator identity and existing authorization.
   Do not expose credentials or raw representations. The version in this runbook
   is a reference, not a fresh observation.
2. Review effective roles, inheritance, scope restrictions and population
   visibility of both identities, using only existing authorized read access.
   The hardening verifier is preliminary diagnostic evidence only.
3. Establish the basis for full target visibility, not merely a successful self
   lookup or agreement on one visible client. If unavailable, record BLOCKED.
4. On already authorized disposable fixtures, plan exact ABSENT and DISABLED
   comparisons, historical UUID provenance, wrong realm, filtered visibility,
   duplicate/contradictory results and provider failures. Do not use the three
   historical incidents for qualification. Creating or changing fixtures and
   attempting mutation/secret-access negative probes require separate approval.
5. Record least-privilege candidates, missing access, and the proposed negative
   checks for review. No new grant is authorized; if existing access is
   insufficient, stop and request a decision. Do not broaden the runtime account.

### D3C.1 — Maintenance exclusion qualification plan

Inventory all SIXPAY instances, restart supervisors, scheduled jobs, in-flight
requests, provisioning/adoption/activation/recovery/entitlement/rotation/revocation
paths, external scripts, IAM operators and other possible writers. Identify
which controls prevent new writes and restarts, including existing valid tokens.
The maintenance flag alone is not an isolation guarantee. Prepare an approved
stop/drain and isolation plan, independently verify it, and prove that the
exclusive recovery lease can hold exclusion through actual TX2 commit. Do not
execute any stop, restart, configuration or IAM action under D3A.1 approval.
A lost guarantee blocks finalization; exact interrupted-version diagnosis is
required before explicit reclaim. No expiry-based takeover.

### Evidence checklist and release gates

For each future qualified execution retain a non-secret reference, provenance,
origin/realm, runtime and independent identity references, exact target and
operation/version, execution nonce, observation time, visibility basis,
confinement, historical UUID evidence where required, and exclusion evidence.
Use protected storage with independently verifiable integrity and controlled
retention; the concrete storage and trust mechanism must be approved first.
Never store raw Keycloak payloads, tokens or secrets. Reports and operator
attestations alone must not be wired into runtime proof ports.

All real-lab qualification gates remain OPEN: IAM visibility and least privilege,
negative controls, historical ownership, complete writer inventory, continuous
exclusion, loss/concurrency tests, and both confinement outcomes on disposable
clients. D3.4 must consolidate applicable non-regression results and obtain
explicit local signoff before V3.04A. No historical incident action or production
deployment is authorized. D3A.1 is documentation only.


## V3.03D.3C.1 — Operational exclusion plan for local reconciliation

Status: PROPOSED FOR OPERATOR APPROVAL; no operational exclusion established.
Reviewed revision: `088adc29fcc0a019710d0fdc88c9609634c5964a`.
This section complements D3A.1; it does not authorize IAM or infrastructure
changes. D3B.2/B.3 retention and conditional composition have reported passing
local tests, not operational qualification. No real incident may be reconciled
until D3.4 signoff. Production remains NO-GO.

### Writer inventory and required controls

The following is the repository-derived candidate inventory. The operator must
complete it with actual running instances, credentials, network routes, direct
access and external automation. An unclassified writer means NO-GO.

| Path / writer | Required exclusion during the recovery window |
| --- | --- |
| Administration `PartnerM2mProvisioningService` and adoption paths | Deny all provisioning/adoption requests, drain active calls and stop all prior backend instances. |
| `PartnerM2mActivationService`, `PartnerM2mRecoveryCompletionService`, recovery assessment and legacy activation paths | Deny competing commands and drain; no restart or retry. |
| `PartnerM2mEntitlementProjectionService` and Security `M2mEntitlementManagementService` | Deny policy replacement, recovery and scope projection; preserve existing policy. |
| `PartnerM2mSecretRotationService`, `KeycloakM2mSecretRotationAdapter`, `HashicorpVaultM2mRotationAdapter` | Fence rotation and Vault writers, including already-started operations and adoption tooling. |
| `PartnerM2mEmergencyRevocationService` | Deny new revocations and all competing recovery requests. Preserve permanent barriers. |
| Security `PartnerMachineIdentityManagementService`, `PartnerMachineIdentityMutationService`, direct persistence and SQL tools | Deny all competing identity, entitlement, journal and audit writers, including direct SQL and other in-process callers. |
| `KeycloakM2mClientAdministrationAdapter`, `KeycloakM2mSecretRotationAdapter` | Only approved token POST and read-only GET operations may reach Keycloak from recovery runtime. |
| `infrastructure/sixpay-vault/provision-m2m-disabled.ps1`, `activate-m2m.ps1`, `partenaire.ps1`, `PROV_4C6_reconcile_managed_lab_client.py`, `PROV_4C7B3_resume_after_HF1.py`, other lab scripts | Stop and prevent invocation; classify remaining scripts by actual behavior, not filename. |
| `infrastructure/docker/m2m-keycloak/prov4c2_keycloak_lab_rotation.py`, `prov4c7e3_validate.py`, `frontend/scripts/prov4d3-real-m2m.mjs` | Exclude real qualification/rotation runners while reconciliation is active. |
| Angular, Swagger, Postman, curl, human admin clients and CI jobs | Deny competing write routes; keep only the qualified human ADMIN reconciliation session. |
| Keycloak realm/master administrators, service accounts, other clients, direct container/host/DB access and external automation | Physical/administrative exclusion independently enforced, including valid tokens, refresh/offline tokens, service-account token issuance and in-flight requests. |
| Docker restart policies, IDE run configurations, Windows services/tasks, CI/CD, other hosts and scheduled workers | Inventory, stop/drain if applicable, prevent restart or reconnect until release. |

Read-only observers are not presumed safe solely from their name. Inspect the
actual commands and restrict them to approved reads. A new backend process
with maintenance enabled is still a potential writer: the flag does not disable
all mutation entry points. D12 protects a client operation, not the whole realm.

### Proposed exclusion design (D3-D04/D05/D08)

Use one isolated local maintenance runtime with a separately controlled
exclusion boundary. The proposed boundary must enforce both of these controls:

1. Exclusive access to the lab data stores and admission to the runtime: only
   the approved recovery invocation can execute the required journal/audit
   writes. Deny other mutation paths at their entry and drain existing work;
   block direct DB access from competing identities/processes. Keep ordinary
   workers and restart supervisors stopped for the entire window.
2. Exclusive read-only access to the actual Keycloak instance: enforce the
   approved token and read endpoints for the recovery runtime and independent
   verifier, and exclude every other IAM mutation path. An independently
   controlled network/admission boundary must also cover Docker-internal,
   host/container and direct administrative access. The runtime account has
   existing write privileges, so access to its credentials alone cannot
   enforce read-only operation. No new Keycloak privileges are requested.

A concrete enforcement mechanism and its owner must be selected and approved
against the live topology before D3C.2/C.3 can qualify a lease. A proposed
method-aware local gateway plus independently controlled network isolation is
acceptable for evaluation, but is NOT installed or approved by this document.
A localhost binding, process lock, maintenance flag, role list, operator
checkbox, token expiry alone or signed diagnostic file is not the boundary.
If an administrator can bypass the boundary without detection or prevention,
continuous exclusion is not established. Do not fabricate a TrustSource.

The current Keycloak Compose is disposable and has no persistent database.
Do not stop/recreate it, reset its volume or import the realm for this plan.
Do not alter historical clients, rotate credentials, modify global roles or
force journal states. Any necessary operational change requires separate
explicit authorization and a preservation/rollback plan.

### Operational sequence and evidence

| Phase | Action and independently checked evidence |
| --- | --- |
| C1-01 | Record actual local topology, realm/instance identity, application revision, process/container identities, listeners, network routes, DB and Vault access, supervisors and external writer owners. Do not export environment values or raw provider representations. |
| C1-02 | Obtain approval for specific stop/drain, admission and exclusion controls; assign an independent owner responsible for maintaining them. Record a non-secret change reference and scope. |
| C1-03 | Under separate operational authorization, close admissions, stop/drain prior processes and external jobs, prevent restart, and establish fencing. Account for outstanding HTTP/SQL/IAM calls and valid tokens; verify completion or absence of pending writers before proceeding. |
| C1-04 | Independently qualify the enforcement boundary on disposable fixtures: ordinary and alternate mutation paths refused, restart/reconnect denied, existing credentials cannot bypass fencing, allowed reads still work. No historical incident probes. |
| C1-05 | Start only the approved maintenance runtime when authorized; verify the genuine human ADMIN session, CSRF, qualified IAM source, protected evidence store and exact target/operation/version. Admit one invocation. |
| C1-06 | Acquire exclusive lease before reading history and before TX1. Retain the boundary throughout TX1, independent and runtime reads, TX2 and physical commit. A lease is not a timeout. |
| C1-07 | Release only after the proxied TX2 returns or failure is diagnosed; do not release durable D12 claims or barriers. If outcome is uncertain, inspect durable state before any explicit recovery. |
| C1-08 | Independently verify journal/audit outcomes and record the window end. Restore ordinary operation only under explicit authorization after confirming no in-flight recovery remains. |

For each phase record UTC observation time, responsible identity (non-secret
reference), enforcement mechanism and scope, independently checked evidence
reference and PASS/FAIL/BLOCKED. Actual host details and diagnostic output remain
outside SCM in the protected evidence store. No token, secret, raw payload or
production data. A report is diagnostic only, not a runtime proof source.

### Handoff to D3C.2/C.3 — lease acceptance criteria

Keep the existing `M2mRevocationOperationalEvidencePort` contract. Bind the
lease to the invocation, human ADMIN actor, target client/partner/correlation,
observed operation UUID and exact version. Before TX1 the historical operation
must match. After TX1 only its expected incremented RECOVERY_IN_FLIGHT claim
may pass. Reclaim of an interrupted operation requires independent diagnosis
of that exact prior version; never infer from age or from the HTTP attestation.
The `TrustSource` used by independent IAM corroboration must refer to the same
live exclusion context and current check; the retained evidence reference is
not a substitute for the physical guarantee.

Lease checks inside SQL transactions must be local and nonblocking. Hold actual
exclusion independently of the last check, including the physical commit gap.
Do not use expiring or automatically reclaimable locks as sufficient proof.
A lost guarantee before TX1 refuses the claim; after TX1 it prevents completion
and preserves the durable claim. A TX2 failure rolls back both journals and the
Security audit. Close is nonthrowing, does not mutate IAM, and releases only
operational exclusion when safe. Never automatically retry or compensate.

Required tests in D3C.2/C.3 and D3D: missing/ambiguous authority; actor, target
or version mismatch; concurrent acquisition; stale/replayed evidence; incorrect
interrupted-version diagnosis; loss before TX1, between TX1 and provider reads,
and before/through commit; exclusion held until completion; failure cleanup;
negative bypass attempts on disposable fixtures; no unauthorized writes.
Unit tests using doubles cannot demonstrate physical exclusion in a real lab.

### C1 acceptance record

| Item | State at documentation delivery |
| --- | --- |
| Repository candidate writer inventory | PREPARED |
| Actual environment and external writer inventory | OPEN |
| Approved concrete boundary and independent owner | OPEN |
| Separate authorization for operational changes | OPEN |
| Stop/drain and fencing evidence | NOT_RUN |
| IAM D3B.1 negative checks and authoritative visibility | OPEN |
| Protected store qualification on actual host | OPEN |
| D3C.2/C.3 implementation and dynamic tests | NEXT after plan approval |

D3C.1 may be accepted as a documented plan only after the owner confirms the
actual inventory and concrete controls. It does not establish operational
quiescence or authorize any real reconciliation. No changes to API, schema,
feature flags, permissions, Java, frontend or deployment configuration.
