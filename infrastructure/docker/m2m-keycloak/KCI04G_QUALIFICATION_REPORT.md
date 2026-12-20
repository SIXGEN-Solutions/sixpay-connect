# SIXPAY CONNECT — KCI-04G qualification report

Date: 2026-12-13. Functional closure with open reservations; local KCI-05 preparation recommended, production NO-GO.

## Reference and evidence boundary

Repository: `SIXGEN-Solutions/sixpay-connect`. Observed branch: `feat/repository-baseline-consolidation-cucumber`. Qualification SHA: `0751887a09b50da384285b9a8e3a80a42f2a9f8b`. GitHub comparison on 2026-12-13: identical; manifest baseline `e0c7599ab3e5e5b51d1247de732d187c39aab4a9` is an ancestor. These are traceability references, not permanent branch rules. Mandatory sources retrieved from GitHub in manifest order, exhaustive review not attested (`INCOMPLETE_CONTEXT` reservation). Local worktree and its HEAD not observed. Runtime evidence below is operator-supplied console output, not commands executed by the report author. No code, contract, configuration, IAM or repository mutation performed for G.7.

## Qualification results

| Lot | Functional result | Evidence and limit |
|---|---|---|
| G.1 | PASS | Existing realm integrated Verify, 303 HTTP requests, 14 operator token requests, 623.05 s, zero writes. Windows performance target not met. |
| G.2 | PASS | Fresh isolated PG volume and master only; HTTPS discovery 200; permanent administrator verified; temporary admin absent; final inventory exit 0. Bootstrap environment absent in runtime printenv; Docker metadata entries unassigned. |
| G.3 | PASS with reservation | Initial Apply created realm, five scopes and admin, 11/11 writes confirmed; interrupted by HTTP 401 in E. Targeted OAuth recovery applied one mutation; integrated Verify reported VERIFIED, zero writes, eight UUID unchanged. One-shot installation not proven. Explicit recovery Apply and Verify exit codes not supplied. |
| G.4 | PASS with reservation | Two successive integrated Apply exit 0; both VERIFIED, 947 calls, 43 token requests and 0/0 writes each. Final Verify exit 0, 0/0 writes. Independent secret continuity deferred; integrated dry-run output not supplied. |
| G.5 | PASS with evidence reservations | NEG-01–05 expected block reasons and exit 2; NEG-06/07 exit 2 only (reasons not supplied). NEG-08: 15 unit tests OK, exit 0. NEG-09: targeted inventory, 11 HTTP requests, zero writes, exit 0; master, eight IAM IDs and OAuth policies preserved. |
| G.6 | PASS with reservation | Both containers recreated, original PG volume retained; existing database/authentication reused; probe exit 0 and Keycloak healthy; integrated Verify exit 0, VERIFIED, 0/0 writes. Printed post-recreation UUID lines not supplied. |
| G.7 | Documentation delivered for local integration | This report, follow-up register and KCI-05 handoff. Git integration and gates pending. |

## Local laboratory baseline

Keycloak 26.8.1, PostgreSQL 15.19 after G.6; HTTPS `https://localhost:8543`, bound to 127.0.0.1. Compose project `sixpay-keycloak-kci04g`, independent PostgreSQL `sixpay-postgres-kci04g`, network `sixpay-kci04g-net`, alias `postgres-kci04g`, volume `sixpay-kci04g-pgdata` mounted at `/var/lib/postgresql/data`. Database `keycloakdb`, role `keycloak_user`. No published PostgreSQL port in initial configuration. The original laboratory is separate; do not reuse its UUIDs or mutate it. No production data or secrets included.

| Identity | UUID last explicitly compared (G.5) |
|---|---|
| master | 7ade744a-fed1-4804-9a21-2a1999f17d64 |
| permanent human administrator (G.2 evidence) | 96bc3be8-8994-4514-8b49-9612b420e01b |
| sixpay-m2m | b53599e0-a33c-46fb-a359-34337e3e5359 |
| payment.confirmation.read | 80ec42f3-526f-4b53-b9ce-90cb0b50287c |
| payment.confirmation.resend | 37cd1cf2-568a-4fa9-8afc-53b5bf1e32b1 |
| payment.confirmation.verify | 13a7a958-a580-4133-8af2-9795a877f179 |
| payment.initiate | c57c165a-699f-4304-ab76-233fd7bfec7f |
| payment.read | 65127c61-9d4c-41d3-a228-4694d513f414 |
| sixpay-m2m-admin | f38882c5-c4fd-488a-a517-ec19ce936b30 |
| service account | fea615d7-4e65-4ec4-a261-f4498d66722f |

Human operator `sixpay-iam-admin`; temporary `admin` absent at G.2. G.6 realm identity checked by explicit argument; remaining printed UUID lines should be recovered from existing output, not by repeating Verify.

## Policy evidence

Realm TLS all, registration disabled; five unassigned Payment scopes and no shared explicit SIXPAY audience mapper. Dedicated admin confidential client, client_credentials, no interactive flows, no default/optional scopes, fullScopeAllowed=false, no dedicated protocol mapper, explicit/effective realm-management role mapping checked (manage-clients, query-clients, view-clients). Wrong secret rejected, users listing 403, offline_access and five Payment scopes rejected, master access denied. Administrative TTL 60 s, RS256 header, no refresh token proven; realm TTL 300 s configured. Header observation is not independent cryptographic JWT verification. Partner JWT, effective entitlements, ownership and production least privilege remain separate gates.

## Performance and incidents

| Campaign | HTTP calls | Operator tokens | HTTP seconds | Total seconds | Writes attempted/confirmed |
|---|---:|---:|---:|---:|---|
| G.1 Verify | 303 | 14 | 623.01 | 623.05 | 0/0 |
| G.3 initial Apply (blocked) | 1311 | 63 | 13680.64 | 13680.77 | 11/11 |
| G.3 Verify | 303 | 14 | 622.10 | 622.13 | 0/0 |
| G.4 Apply 1 | 947 | 43 | 1943.51 | 2000.84 | 0/0 |
| G.4 Apply 2 | 947 | 43 | 1943.41 | 1943.50 | 0/0 |
| G.4 Verify | 303 | 14 | 621.45 | 621.48 | 0/0 |
| G.6 Verify | 303 | 14 | 626.09 | 626.12 | 0/0 |

HF01 read-only path: three inventories in each successful Verify. Mean total 623.195 s; range 621.48–626.12 s. Windows IPv6 localhost fallback diagnosed earlier (approximately 2 s refused IPv6 versus ~21.5 ms forced IPv4); no HF02 authorized. RHEL performance unqualified. Initial HTTP 401 on scope protocol-mapper GET: cause unproven; possible sleep/token expiry, not established. Subsequent clocks aligned within one second; targeted recovery and repeated Verify/Apply succeeded. No blind retry or rollback. Other incidents: PostgreSQL password authentication fixed in dedicated lab; PowerShell quote loss and missing temporary Python file corrected; empty baseline variable and unassigned Docker env entries caused false positives. No repository fix required for G.2–G.6.

## Persistence and backup evidence

G.6 backup `keycloakdb-before-persistence-qualification-20261213-155257.dump`, 261783 bytes, dump/list/copy exit 0. G.4 baseline `keycloakdb-kci04g-fully-installed-baseline-20261213-133914.dump`, 261264 bytes, dump/list/copy exit 0. Archive listing is not restore proof; keep actual dumps outside Git with restricted access. PG ID before `9991409c82f18ac132cb49ea96004bcc39b5f9f68c56564bf83e5f98640f3fd9`, after `8f9fb0a8fa562b42d4a90ee9fb4583a8e1643d4c442d3be149788e3c88c1ea60`; volume creation timestamp unchanged `2026-12-13T02:31:41Z`; logs skipping initialization; application DB connection exit 0. Keycloak ID before `4b91ddf6e9af07251ad74680a66db3067f43edc00ee84eced77c10176358786a`; change confirmed by operator, new ID not supplied. Compose recreation exit 0, probe OK, Verify exit 0. No fresh Apply needed.

## Gates and decision

Prior owner-reported HF01 backend Maven and static gates succeeded; not rerun for documentation and not independently tied to a fresh local HEAD here. G.5 targeted unittest suite exit 0. No additional runtime gates run for G.7. Repository hygiene, applicable documentation gates and git diff/status must be run when integrating the documents. CI not triggered or validated by this delivery. See [follow-up register](KCI-04G-FOLLOWUP-01.md) for open controls and [KCI-05 handoff](KCI05_HANDOFF.md) for next scope. Local progression recommended, not unconditional industrial acceptance or production authorization.

## Sources at qualification SHA

- `infrastructure/docker/m2m-keycloak/IAM_BOOTSTRAP_KCI04.md`, `KCI04A_IAM_MATRIX.md`, `ADMINISTRATION_IAM_RUNBOOK.md` (same directory).
- `documentation/contracts/external/keycloak-m2m-client-administration-integration-v1.md` and contract registry.
- Operator console evidence G.1–G.6 in qualification conversation; no raw logs, credentials or generated test reports committed.
