# PROV-2B — Keycloak M2M Client Administration (outbound provider contract)

> Contract ID: `keycloak-m2m-client-administration-integration-v1`  
> Lifecycle: `ACTIVE_MVP`  
> Approval: `APPROVED`  
> Generation policy: `ACTIVE`  
> `codeGenerationAllowed: true`  
> Approved by the project owner for local PROV-2B adapter implementation only. The registry remains authoritative. Production deployment, privileged realm access, vault/rotation, inter-realm isolation and effective Payment scope verification are NOT approved by this change.

## Scope and ownership

- Producer: SIXPAY `administration` domain (outbound calls); provider: Keycloak Admin REST API.
- Keycloak is the authoritative system for OAuth2 clients. `security` retains the machine/Partner binding.
- Realm dedicated to SIXPAY M2M only. No new SIXPAY REST endpoint, Payment operation, DB table or migration.
- Reference version: Keycloak 26.8.1, validated **only in disposable local laboratory**.
- Production version, realm, TLS, network boundary and safe credential storage require separate approval.

## Confirmed design decisions D01–D05

- D01 Administration owns this outbound integration. `bootstrap` remains composition-only.
- D02 Dedicated administrative service account; smallest effective privileges possible.
- D03 Newly created M2M clients start `enabled=false`; activation is beyond PROV-2B.
- D04 OAuth2 `client_credentials`; secret external to Git, runtime injection; MVP credential storage in restricted directories outside Git is approved as the storage mechanism (KCI04-D06); documented manual rotation/revocation remains required. Vault adoption is deferred to a subsequent project phase.
- D05 Unknown mutation outcome -> exact read/reconciliation; no blind POST retry.

## KCI04-D06 — MVP credential storage decision (2026-12-12)

The project owner approved restricted-directory storage outside source control for
MVP M2M credentials. This decision changes only the credential storage prerequisite;
it does not authorize production operation or additional IAM permissions.
Credentials must remain externalized and injected through existing runtime settings.
Directory and file access must be limited to authorized operators and the required
runtime identity; runtime access should be read-only where feasible. No secrets in
Git, command-line arguments, logs, audit, API responses or application databases.
Protect backups and transfers, verify effective OS permissions, and document manual
renewal/revocation and recovery before production. Exact paths and ACLs are subject
to operational qualification (KCI-07). Vault adoption is deferred; existing local
Vault/rotation implementation and its disabled-by-default flags are preserved.
No filesystem fallback is authorized for the separate automated rotation workflow.
All other contract constraints and production qualification gates remain unchanged.

## Provider operations (verify against deployed Keycloak version)

| Action | Provider method/path | Contract limits |
|---|---|---|
| Admin token | POST `/realms/{realm}/protocol/openid-connect/token` | `grant_type=client_credentials`, confidential admin client |
| Exact lookup | GET `/admin/realms/{realm}/clients?clientId={clientId}&search=false` | ClientId exact; no secret exposure |
| Read | GET `/admin/realms/{realm}/clients/{uuid}` | UUID != public clientId |
| Create | POST `/admin/realms/{realm}/clients` | Disabled confidential service-account client, no interactive flow, no Payment grant |
| Disable | PUT `/admin/realms/{realm}/clients/{uuid}` | Only previously recognized SIXPAY-managed client; never enable |

Provider response 201 does not prove effective scope isolation. Verify realm defaults/mappers.

## PROV-4C.7B — approved local audience foundation

- Create a disabled client with its dedicated `sixpay-api-audience` mapper in the client representation.
- GET `/admin/realms/{realm}/clients/{uuid}/protocol-mappers/models` verifies the mapper.
- Mapper: `oidc-audience-mapper`, configured custom audience, access token true, ID token false.
- No mapper repair, deletion, global scope change or automatic migration of historical clients.
- No blind retry. Effective role isolation and concurrency require independent validation.
- Local only; no production authorization.

### PROV-4C.7B.2-HF1 — Keycloak 26.8.1 representation compatibility

The local lab returned a disabled managed client with a null/omitted
`authorizationServicesEnabled` and the expected audience mapper. Keycloak
26.8.1 `ModelToRepresentation.toRepresentation(ClientModel, KeycloakSession)`
sets the authorization flag to true only when the authorization feature is
available and a resource server exists. The adapter therefore accepts only
absent/null or boolean false for that flag, with no non-null authorization
settings. True and malformed values remain rejected; all other client
restrictions are unchanged.

The dedicated mapper may include the following recognized provider defaults:
`introspection.token.claim` = `"true"`, `userinfo.token.claim` = `"false"`, and
`lightweight.claim` = `"false"`. Each is optional but, when present, must match
its exact string value. The three original mapper properties remain mandatory.
Additional audiences, unknown configuration keys, additional mappers and
business scopes remain forbidden. No provider mutation, role grant, or scope
repair is introduced by this normalization. Real JWT proof, effective role
isolation and concurrency validation remain separate gates.

Source: Keycloak 26.8.1 `server-spi-private/src/main/java/org/keycloak/models/utils/ModelToRepresentation.java`.

## Security and uncertainty

- Local trial showed `query-clients` + `view-clients` + `create-client` -> 403 for the Admin REST POST; adding `manage-clients` in disposable realm -> 201 and successful disable.
- `manage-clients` may manage other clients in the realm; realm isolation and an app-side marker are **not** hard boundaries for a compromised administrative credential.
- Approved effective role policy, inter-realm negative test, client ownership evidence, scopes and effective restricted-directory credential protection remain outstanding controls.
- Any 401/403 fails closed. A 5xx/timeout after POST/PUT is an UNKNOWN outcome; read state but never blind retry.
- Never log, audit or expose the admin secret/access token or client secrets. Never persist access tokens or secrets in SIXPAY application databases or audit records. Authorized credential storage outside Git in restricted directories and normal provider-side credential storage are not prohibited by this rule.
- No admin REST API for SIXPAY users; no Payment scopes automatically assigned.

## Approval prerequisites and decision

1. Architecture and Security/IAM approve realm isolation and residual `manage-clients` risk.
2. Integration owner confirms target Keycloak version and actual Admin REST representation.
3. Ops approves restricted-directory access controls and runtime credential injection for the MVP, bootstrap, manual rotation, revocation, TLS and monitoring. Vault is not an MVP prerequisite.
4. Contract owner approves source/target, physical interface, and exact registry lifecycle/approval/generation flags.
5. Only after approval may the registry be changed to `approvalStatus: APPROVED`, `generationPolicy: ACTIVE`, `codeGenerationAllowed: true`; this patch does **not** make that decision.

**Until then this document does not authorize code generation, enabling clients, or production deployment.**


## PROV-4C.5 — approved LOCAL-only outbound rotation extension

This addendum is limited to the project owner's approved isolated-lab workflow.
It does not authorize production administration, scopes or secret delivery.

- `POST /admin/realms/{realm}/clients/{uuid}/client-secret`: rotate once and obtain a transient new value.
- `DELETE /admin/realms/{realm}/clients/{uuid}/client-secret/rotated`: explicitly invalidate the old value after partner adoption.
- OAuth2 client_credentials checks prove old and new credentials during overlap and the new-only credential after finalization.
- `uuid` is looked up by exact owned `clientId`, never inferred or used from an untrusted request.
- Network/5xx uncertainty must remain unresolved, without automatic retry; no secret in logs, errors, database or response.
- Runtime feature `sixpay.administration.m2m-rotation.enabled` defaults to false. No provider-specific vault API is approved.

## PROV-4C.7C.1 — local entitlement projection extension

C-DEC-01–07 approved by project owner for local implementation only. This extension covers explicit optional-scope associations, not realm mutations or changes to previously approved provisioning/rotation operations. Security owns desired and effective authorization. No runtime grant endpoint until the durable inter-operation barrier and per-request Security check are validated.

Keycloak 26.8.1 Admin REST reference: https://www.keycloak.org/docs-api/26.8.1/rest-api/ . Resolve exact managed client by clientId as in B, then use provider UUID. Resolve the five pre-created client scopes by exact unique names using GET `/admin/realms/{realm}/client-scopes`. Scope configuration must be reviewed by an independent IAM operator: OIDC, included in token scope, no role mappings or protocol mappers that introduce privileges or extra audiences. Never create or modify realm scopes or role assignments in this adapter. Default-scope associations are immutable except for the narrowly bounded new-client normalization below.

| Method | Path under `/admin/realms/{realm}` | Purpose |
|---|---|---|
| GET | `/clients/{client-uuid}/default-client-scopes` | Verify no default scopes |
| GET | `/clients/{client-uuid}/optional-client-scopes` | Read exact assigned scopes |
| PUT | `/clients/{client-uuid}/optional-client-scopes/{clientScopeId}` | Attach a previously approved optional scope |
| DELETE | `/clients/{client-uuid}/optional-client-scopes/{clientScopeId}` | Detach a previously approved optional scope |

Resolve scope IDs from provider catalog, never from untrusted client input. Preserve the dedicated audience mapper and all HF1 restrictions. No change to fullScopeAllowed, interactive flows, client enabled state, secrets, ownership marker or default scope set. Remove before add. Check exact readback, including absence of unexpected associations and non-empty IDs. Empty readback is not sufficient if the admin credential lacks scope visibility; prove visibility and permissions in the lab before any grant. 401/403 fail closed; 5xx or timeout leaves unknown state; no blind retry, no automatic grant or repair. No expansion of admin privileges is authorized. Effective JWT claims and cross-client isolation must be verified in the lab. See `documentation/architecture/security/m2m-entitlements.md` for durable reservation and runtime prerequisites.

## Native service-account association normalization (HF01, local only)

After a confirmed POST 201 for a newly created managed disabled partner client,
Administration may detach exactly one native `service_account` default association.
Verify exact client identity, UUID, ownership marker, disabled state, all existing
OAuth2 restrictions, dedicated audience mapper and zero optional associations.
The only eligible default association is `service_account`; resolve its UUID
from the client's default associations. Use the existing authorized association
reads and DELETE `/admin/realms/{realm}/clients/{client-uuid}/default-client-scopes/{clientScopeId}`.
Require HTTP 204 and read back the same UUID, disabled state, empty default and
optional associations and unchanged restrictions and mapper. Any uncertain result
fails closed; no blind retry. No repair of existing clients or uncertain creations,
realm scope deletion, privilege expansion or production authorization.

## Emergency revocation reconciliation — approved local target

REC-D01–D17 authorize a specialized read-only confinement proof for the
Administration reconciliation contract. Implementation and runtime qualification
are pending. The existing provisioning/activation/rotation/entitlement lookup
semantics are unchanged. No new provider mutation or privilege is authorized.

- Use the existing authenticated exact client lookup in the configured, independently
  verified realm. ABSENT requires a successful, well-formed, genuinely empty
  result with independently verified current effective visibility of the target
  client population. Historical hardening evidence or an empty response alone is
  insufficient. The IAM operator must independently establish effective privileges,
  realm identity and absence of concurrent external IAM changes; without a
  reliable, current proof tied to the execution, refuse finalization.
- DISABLED requires one exact result, valid provider identity, the managed marker
  `sixpay.prov2.managed=true`, explicit boolean `enabled=false`, and matching
  historical local ownership. The admin client itself is excluded. A missing,
  malformed or non-boolean enabled field is not false. A recreated or unmanaged
  client, inconsistent identity, unexpected result, or multiple matches is not
  evidence. Do not repair it.
- Authentication/authorization errors, timeout, throttling, 5xx, null/malformed
  body, filtered or ambiguous result and insufficient visibility never prove
  absence. No blind retry; no create, enable, disable, delete, scope, mapper,
  secret or realm mutation. Administrative token acquisition and approved reads
  remain permitted. No additional privileges or provider endpoints authorized.
- Preserve the proof kind, exact target and realm, time and non-secret visibility
  evidence reference through the dedicated Security reconciliation audit. No
  tokens, credentials or raw provider responses in persisted evidence.

## Independent evidence design boundary (V3.03D.3A.1)

D3-D01–D3-D08 are approved design orientations for local qualification, not a
provider contract expansion. The existing approved operation table and
REC-D01–D17 limits are unchanged. No new endpoint, privilege, credential
configuration or provider mutation is authorized by this addendum.

The future independent authority must differ from the runtime administrative
account and independently establish actual instance/realm identity, effective
visibility of the runtime account over the target population and current target
state. Its observation precedes the runtime observation and is bound to the
same execution and D12 claim. Exact lookup and direct UUID read retain their
existing semantics; two empty responses are insufficient without independently
established visibility. DISABLED requires independent historical UUID ownership.
The existing one-minute proof window and continuous exclusion of competing IAM
changes remain mandatory through finalization as applicable.

Reuse already authorized independent read access where suitable. `query-clients`
and `view-clients` are candidates for least-privilege qualification only, not
approved grants or evidence of sufficient visibility. Establish effective access
including inherited roles and scope mappings. Demonstrate no unauthorized
mutation, secret access, role administration or cross-realm access for a future
read-only verifier. Do not grant `manage-clients` to that verifier as a shortcut.
Any additional IAM identity, permission, endpoint, credential configuration or
negative mutation probe requires explicit separate authorization and applicable
contract/governance review before execution. No mutation probe against historical
clients or live incident data. A privileged operator's existing read access is
not automatically suitable for an automated verifier.

Retain only non-secret independently verified evidence linked to the existing
Security audit reference. Missing, ambiguous, stale, filtered or contradictory
proof fails closed. No retries, claim expiry, client repair or barrier release.
See the V3.03D.3A.1 section in
`documentation/architecture/security/m2m-entitlements.md` and the local IAM
runbook for qualification gates. Runtime source implementation and qualification
remain pending; production NO-GO.
