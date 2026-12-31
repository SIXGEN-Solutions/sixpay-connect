# SIXPAY CONNECT — KCI-05 qualification report

Status: functional closure with open qualification reservations; production NO-GO.
Campaign: 14 December 2026 local time, extending into 15 December UTC. Repository: `SIXGEN-Solutions/sixpay-connect`. Observed branch: `feat/repository-baseline-consolidation-cucumber`; qualified reference: `65035e2b054d1eec83728205e52caed273764929`. GitHub comparison at closure: identical; manifest baseline `e0c7599ab3e5e5b51d1247de732d187c39aab4a9` ancestor, 151 commits ahead, zero behind. The selected revision for a future task must be supplied independently; this report is evidence, not a permanent branch selection.

## 1. Scope and authority

Local qualification of managed M2M provisioning, activation, entitlements, real JWT use, partner isolation, manual credential rotation and durable revocation. No production deployment, privilege expansion, automated Vault adoption or financial settlement authorized. Existing module boundaries and contracts remain binding. `KCI05_HANDOFF.md` describes the starting state; this report records actual results and deviations. Context `INCOMPLETE_CONTEXT`: all manifest alwaysLoad sources retrieved at closure, excerpts reviewed; exhaustive review not attested. AGENTS, engineering context and manifest retrieved first, master last. Connector call limit prevented completion of the additional source-loading batch. Local Git worktree not observable. No fresh Maven or documentation gate executed by assistant.

## 2. Environment and preflight

Keycloak 26.8.1 HTTPS `https://localhost:8543`, realm `sixpay-m2m`, persistent PostgreSQL laboratory; project `sixpay-keycloak-kci04g`, network `sixpay-kci04g-net`, volume `sixpay-kci04g-pgdata`. Preserve old labs and existing baseline backup. Realm UUID `b53599e0-a33c-46fb-a359-34337e3e5359`; runtime administration client `sixpay-m2m-admin`; separate human operator `sixpay-iam-admin`. Audience `sixpay-api`, RS256, partner TTL 300 seconds, admin TTL 60 seconds. Discovery and JWKS successful in prior local probes; runtime admin token and exact lookup HTTP 200 using Java probe. Backend Spring Boot 4.1.0 started, health UP reported, profiles `standalone,integration,customer-banking-enabled,m2m-local,payment-banking-local`. Strict M2M entitlements enabled, recovery maintenance disabled. Automated rotation remains disabled/deferred.

Local JVM truststore `sixpay-platform-truststore-v2.p12` (external to repository) with public CA material and laboratory CA, passwordless PKCS12, configured with `JAVA_TOOL_OPTIONS` trustStore and trustStoreType. Java HTTPS discovery/JWKS probe HTTP 200, exit 0 reported. Independent inventory, integrity and filesystem ACL proof remain open. Regional dedicated `amplitude-payment-client` SSL bundle unchanged; no TLS verification bypass authorized. Windows curl revocation best-effort was local-only diagnostic, not production policy. Regional lookup timed out over HTTPS and reportedly also HTTP; later response obtained, but root cause and repeatable HTTPS/mTLS proof not established.

## 3. HF01 — defect and bounded correction

Initial client `socadel-m2m-kci05` created disabled in Keycloak but provisioning returned 409 `Identity provider provisioning conflict`: native `service_account` default association violated zero-default-scope invariant. The historical lab reportedly did not exhibit this association; exact cause of difference not established. Do not infer a version regression without comparative evidence.

HF01 committed at qualified SHA, previous reference `0a5ff99b38cbdba8c54a2b25f04b52c5716ef475`. Five-file change: Administration Keycloak adapter, HTTP test, external Keycloak administration contract, contract registry and `documentation/architecture/security/m2m-entitlements.md`. New creation path removes only the native association after confirmed creation and validation; preserves zero default/optional scopes at provisioning and refuses automatic repair of existing or uncertain creations. No realm scope deletion, no blind retry. User reported Maven and documentation gates green after applying HF01; exact logs/exit codes not supplied in closure evidence, not independently rerun. Two new managed clients subsequently provisioned successfully. Preserve initial incident; see `KCI-05-FOLLOWUP-01.md`.

## 4. Functional evidence matrix

| Scenario | Observed result | Disposition |
|---|---|---|
| SOCADEL HF01 creation | SIXPAY confirms disabled Keycloak/Security, policy v0 CONFIRMED empty; Keycloak dedicated scope only, client authentication/service account ON, interactive flows OFF | PASS functional |
| Before activation | HTTP 401 invalid_client | PASS |
| Activation | SIXPAY both active; independent Keycloak enabled later confirmed | PASS |
| JWT with no grant | HTTP 200, empty scope, RS256, expected issuer/audience/azp, TTL 300 s | PASS |
| GET with no scope | 403, fictitious reference | PASS |
| Assign initiate | Security v1 CONFIRMED; Keycloak optional only | PASS |
| Token scope selection | No requested scope: empty; initiate requested: issued; read unassigned: HTTP 400 invalid_scope | PASS |
| Initiate laboratory Payment | Successful response, 110 XAF, AWAITING_OTP | PASS functional |
| Read own payment without read | HTTP 403 | PASS |
| Add read | v2 CONFIRMED, both scopes Optional, no Default | PASS |
| Read own payment | HTTP 200, PENDING_CONFIRMATION, 110 XAF | PASS |
| Withdraw read | v3 CONFIRMED, only initiate Optional; GET 403 | PASS functional; same-token unexpired evidence open |
| After withdrawal | Combined scope request 400, initiate-only request 200, GET 403 | PASS |
| GUINESS provisioning and activation | Enabled, SQL confirms distinct partner and policy v1 | PASS |
| Cross-partner GET | GUINESS token acquisition 200; SOCADEL payment GET 404 PAYMENT_NOT_FOUND, no payment data returned | PASS functional; exact JWT used in GET not independently captured |
| Manual rotation GUINESS | Old secret 401 unauthorized_client, new secret 200, optional scopes unchanged, JWT claims correct | PASS functional; IAM audit and before/after Security evidence open |
| SOCADEL read restored | v4 CONFIRMED; fresh token 200, GET 200 | PASS |
| SOCADEL revocation | Keycloak Disabled; fresh token request 401; GET with previously issued token 403 | PASS functional; exact same-token/time proof open |
| Wrong issuer/audience/signature, expired token, non-confirmed policy/provider failure | No dedicated live evidence supplied | NOT RUN in this campaign; retain for applicable security qualification |

Payment reference `PAY-69566DFF80C545BEAE678E6E75`, external reference `KCI05-SOCADEL-E2E-001`; received 2026-12-14 23:39:37.542272 UTC, last observed PENDING_CONFIRMATION, finalizedAt null. No OTP confirmation or debit demonstrated; do not claim settlement. No further financial action required for this campaign. Successful authenticated backend calls support real JWT acceptance; decoded claims alone are not signature proof. No raw JWT or secret retained in this report.

## 5. Persisted qualification (user-executed Q01–Q09)

Migrations inspected: V100, V700–V705, V806, V808–V809. Results supplied in conversation, not independently queried. Scope limited to three qualification client IDs.

| Client | Partner | Security enabled | emergency_revoked | Policy | D12 revocation_reserved |
|---|---|---|---|---|---|
| socadel-m2m-kci05 | SOCADEL-PAY-2026 (D12) | No identity row | N/A | None observed | false |
| socadel-m2m-kci05-hf01 | SOCADEL-PAY-2026 | false | true | v4 CONFIRMED | true |
| guiness-m2m-kci05-hf01 | GUINESS-PAY-2026 | true | false | v1 CONFIRMED | false |

Both partner records ACTIVE. Both HF01 policies retain DESIRED and EFFECTIVE `payment.initiate` and `payment.read`; revoked SOCADEL is blocked by identity state, not by deleting policy. Do not modify stored scopes manually. Five entitlement operations CONFIRMED with consecutive versions (SOCADEL 0→1→2→3→4; GUINESS 0→1).

D12: 11 operations, 10 COMPLETED (2 provisioning, 2 activation, 5 entitlements, 1 revocation), 1 UNRESOLVED (initial provisioning). All nominal HF01 operations version 2. Manual rotation performed directly in Keycloak, not an Administration D12 ROTATION operation.

| Client | Operation | Correlation ID | Outcome |
|---|---|---|---|
| SOCADEL initial | PROVISIONING | 4eb6a211-b2c3-4d64-992d-2524a5678a83 | UNRESOLVED |
| SOCADEL HF01 | PROVISIONING | 5f05cb1b-1e75-41ab-b33a-e45f96d9865b | COMPLETED |
| SOCADEL HF01 | ACTIVATION | ca3838e1-3491-4fc0-b9a6-dd62c69140bb | COMPLETED |
| SOCADEL HF01 | ENTITLEMENTS v1 | f5dabc02-0d34-4b50-8011-e0ed68b5fec2 | COMPLETED |
| SOCADEL HF01 | ENTITLEMENTS v2 | 08f5822b-1992-4cc0-b919-a393dee41b09 | COMPLETED |
| SOCADEL HF01 | ENTITLEMENTS v3 | 463f4ed8-2859-4881-850a-5b7026c014ab | COMPLETED |
| SOCADEL HF01 | ENTITLEMENTS v4 | cb6f46d9-3579-435b-9f18-e4c27f8e6154 | COMPLETED |
| SOCADEL HF01 | REVOCATION | 1832be03-8dfb-49a1-9d31-d95131943830 | COMPLETED |
| GUINESS HF01 | PROVISIONING | 2a9151be-0e7b-445e-a573-d59122603eba | COMPLETED |
| GUINESS HF01 | ACTIVATION | 38d982b5-7f29-4a11-aae2-bcb5e4e0bdad | COMPLETED |
| GUINESS HF01 | ENTITLEMENTS v1 | 18f0cc8b-048b-4c58-8d2a-4592c6b67f1a | COMPLETED |

Revocation chronology (2026-12-15 UTC): D12 created 00:10:29.650541; emergency row created .666433; Security updated .676473; audit REVOKED .680601; emergency row COMPLETED .827213; D12 COMPLETED .836115. Elapsed recorded D12 timestamps 185.574 ms; not a latency SLA. Common correlation ID above. This is consistent with nominal ordered completion, not proof of all crash/transaction failure scenarios.

Audit: 20 rows (15 SOCADEL, 5 GUINESS). Counts: LINK_CREATED 2; LINK_ENABLED 2; LINK_DISABLED REVOKED 1; ENTITLEMENT_REPLACE_RESERVED 5; ENTITLEMENT_GRANTED 4; ENTITLEMENT_REMOVED 1; ENTITLEMENT_PROJECTION_RESULT CONFIRMED 5. All five entitlement correlations have confirmed projection outcome. Intermediate PENDING audit records are not pending operations. No initial Security identity or audit row for failed creation in targeted query. Rotation IAM audit not included in these SQL results.

## 6. Reservations and closure decision

See `KCI-05-FOLLOWUP-01.md` for tracked reservations and `KCI06_HANDOFF.md` for sequencing. KCI-04G follow-ups are not waived. Preserve revoked and unresolved clients; GUINESS remains active in isolated lab for authorized follow-up only. No reactivation, blind retry, SQL repair or removal of evidence. Full security negative tests, Regional mTLS proof, credential storage/ACL/integrity, manual rotation IAM audit, and exact token-time evidence remain open. Automated Vault rotation not qualified and deferred. Context review incomplete; no claim of REPOSITORY_VALIDATED. Documentation prepared outside worktree; no Git commit/push or runtime changes. Functional closure with reservations accepted in conversation; GO to prepare KCI-06 only, production NO-GO.
