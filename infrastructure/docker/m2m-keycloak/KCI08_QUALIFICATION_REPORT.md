# KCI08 — Final qualification and engineering closure

## 1. Scope and evidence boundary

- Repository: SIXGEN-Solutions/sixpay-connect.
- Implementation reference reviewed for closure: `9f84ce77bb45205213cfb024ecb18dd83d396559`.
- F05 predecessor: `6a58f844cb8602980e3251748b0d734ef93b198b`.
- Operator evidence supplied on 19 December 2026. The reference is historical
  traceability for this qualification, not a permanent authoritative branch.
- Engineering status: **qualified within the reported LOCAL runtime and
  offline policy scopes; documentary closure subject to the closure gates**.
- STAGING/PRODUCTION deployment and admission: **NOT_RUN / NOT APPROVED**.

This is an authored qualification synthesis for maintenance and handover,
not a generated test report or a deployment authorization. Raw logs, captures,
credentials, actual infrastructure inventories, protected configuration,
archives and their operational evidence remain outside Git.
Runtime results below are the operator's reported results, not a new execution
by the author of this document. Earlier runtime evidence predates the
F01–F05 generalization; it is not a fresh proof of the final SHA on a live host.

## 2. Confirmed implementation

F01–F05 use a common operational interface, with environment-specific target
admission rather than separate copies of the scripts. The current sources
and [operations runbook](OPERATIONS_RUNBOOK.md) govern the exact arguments.

| Capability | Implementation / qualification scope |
| --- | --- |
| Target and endpoint policy (F01) | `iam_target.py`, `keycloak_ops.py`; explicit profile, pinned HTTPS targets, approved private address policy for non-LOCAL |
| Installation, initialization, finalization and lifecycle (F02) | `keycloak_installation.py`, `keycloak_finalize.py`, `keycloak_lifecycle.py`; Docker PostgreSQL or native PostgreSQL adapter |
| Backup, restore and maintenance (F03) | `keycloak_recovery.py`, `keycloak_maintenance.py`; provenance, checksum, version and isolated-target guards |
| Linux operating kit (F04) | [Linux kit](config/linux/README.md), permission audit, backup job and opt-in systemd templates |
| Cross-layer policy tests (F05) | [Qualification tests](tests/test_kci08_qualification.py); real CLI input paths with synthetic files, external process/network calls forbidden |

The implementation reference is Keycloak 26.8.1 and PostgreSQL 15,
not an approval of a later image. Keycloak uses production-mode HTTPS on
loopback; Caddy terminates client-facing HTTPS, validates the upstream
certificate and limits exposed paths. The IAM database is separate from
business data. PKI and external configuration are provisioned independently.
Do not use the disposable M2M-1 demo as an operational installation.

### Environment capability and qualification matrix

| Operation | LOCAL | STAGING / PRODUCTION |
| --- | --- | --- |
| Install, initialize, finalize, stop/start/restart | Reported KCI08 live qualification with dedicated Docker PG (initialize interrupted; controlled finalization) | Offline admission qualified for both DB strategies; live target checks and approvals required |
| Verify | Reported TLS, discovery, JWKS and path checks | Offline plans qualified; site runtime not executed |
| Backup | Operational and pre-upgrade local archives verified | Offline admission and scheduling plan; live backup not executed |
| Restore | Isolated SQL restored, identities read back; service kept offline | Offline admission; live restore not executed |
| Rollback | Isolated SQL restored from pre-upgrade archive; service kept offline | Offline admission; live rollback not executed |
| Upgrade | Preparation / pre-upgrade backup only; actual candidate upgrade blocked | Same guarded preparation only; no migration qualified |
| Reset | Explicit disposable LOCAL Docker plan only in KCI08; no live reset claimed | Forbidden |
| Native PostgreSQL | Adapter and offline policies; KCI08 live proof used Docker PG | Adapter and offline policies; actual database connectivity/TLS/privileges pending |
| Linux permissions and timer | Unit and offline checks; no timer activation claimed | Real Linux fixture ownership/modes and reviewed-plan checks; no deployed timer claimed |

A non-LOCAL operation requires the applicable explicit target, reviewed
successful dry-run, exact confirmation, external approval and deployment-host
checks. A dry-run is not approval. Follow the operation-specific flags in
the runbook; do not substitute LOCAL for a remote profile.

## 3. Reported runtime qualification — KCI08

| Check | Reported result / limitation |
| --- | --- |
| PKI and DNS | Lab CA and Keycloak/Caddy leaves generated; chain verification OK; local DNS resolves to loopback |
| PostgreSQL | Dedicated container and empty IAM database prepared; readiness and actual IAM authentication/privilege checks passed |
| Caddy | Isolated service configuration validated and started; canonical admin path returned 403; initial 502 was expected while upstream absent |
| Fresh Keycloak | Install returned 0; healthy, loopback-only port; master/bootstrap identities observed |
| IAM initialization | First attempts interrupted; permanent admin already created; verified resume preserved its UUID; IAM B/C/D/E then created and verified, temporary admin retired |
| Post-retirement state | HOTFIX02 finalization returned 0; bootstrap assignments absent; permanent human administration, realm, scopes, technical client and service-account identities verified; post-initialization backup made |
| Lifecycle | Stop, repeated stop, start, repeated start, restart passed; same container identity, unchanged PostgreSQL runtime and JWKS; IAM continuity verification returned 0 |
| OAuth policy | Administrative token RS256, 60 s, no refresh token; realm token TTL 300 s; technical client wrong-secret/master denial and privilege checks reported |
| Partner integration | Dedicated JVM truststore imported the KCI08 CA, direct and canonical HTTPS returned 200; backend health UP; supplied partner token claims show canonical issuer, audience sixpay-api, RS256 header, 300 s TTL, empty scope versus requested payment.read. Claims alone are not independent JWT signature verification or full payment E2E evidence |
| Operational backup | Archive catalog and SHA256 verified; manifest and PostgreSQL 15 version evidence reported |
| Isolated restore | SQL restore returned 0; master and M2M realms, human/technical/partner IDs read back; partner client disabled; no restored Keycloak started |
| Rollback | Operational archive rejected; pre-upgrade archive verified; isolated SQL rollback returned 0; same IAM inventory read back; restored runtime left offline |
| Source preservation | Source Keycloak and PostgreSQL reported healthy and unchanged during restore/rollback |

Do not claim historic pre-retirement technical-secret continuity across the
interrupted initialize: the prior in-memory digest was unavailable. Finalize
verified current credential stability, not this missing historic comparison.
Do not equate SQL restore with functional recovery, RTO acceptance, or live
failover. Keep restored signing identities offline until independently approved.

## 4. Non-regression and qualification of generalized policies

Counts are reported test cases (including platform-specific skips), not
the number of individual assertions or subtests.

| Phase | Targeted result | Full suite reported |
| --- | --- | --- |
| F01 | 12 tests OK | 238 OK |
| F02 | 15 tests OK | 253 OK |
| F03 | 20 tests OK | 273 OK |
| F04 | 21 tests OK, 1 skipped | 294 OK, 1 skipped |
| F05 | 11 tests OK, 1 skipped on Windows; Linux gate exit 0 | exit 0 (305 expected from 294 + 11; final output count not supplied) |

F05 operator gates: dry-run, apply, targeted tests, full Python tests,
Linux tests, repository hygiene, Git diff check and idempotence all reported
exit code 0. Linux systemd template verification and calendar parsing
were reported successful during F04; WSL Windows-mounted unit files
produced executable/world-writable warnings. Install units with the
documented root ownership and mode 0644 on the actual Linux host; the
warning is not an acceptable production file policy.

GitHub comparison for closure: one commit after the F05 predecessor,
changing only OPERATIONS_RUNBOOK.md and adding test_kci08_qualification.py;
no operational implementation changes in that commit. The manifest baseline
was observed to be an ancestor of the selected reference.

## 5. Lessons retained in operational procedures

- Use a protected prompt for each intended administrator/CA credential.
  Do not introduce an extra lab-only passphrase-length constraint, expose
  secrets, or blindly retry an interrupted initialization.
- If initialization stops after human admin creation, inspect identities
  before controlled resume. If bootstrap is already retired and final
  runtime recreated, use finalize rather than replay initialization.
- A bare Docker environment name can be an unset marker in Compose v5.7.0;
  assignments, including an explicit empty value, are not acceptable
  bootstrap variables in the final runtime. Use the shared parser and
  post-retirement verification, not a name-only grep.
- Validate PKI mounts as the actual non-root container identity. A Windows
  bind mount showing 0777 is not a valid Linux permission design. Preserve
  the native Linux or explicitly qualified mount ownership and access.
- In WSL curl use an explicit hostname with --noproxy rather than an
  unquoted wildcard crossing shells. Use a readable CA path. Windows
  Schannel lab revocation limitations require separate handling; do not
  disable TLS validation or relax production revocation policy.
- Check actual Docker network subnets against host/VPN/WSL routes and
  existing pools before allocation. Never prune or change another
  laboratory to resolve exhausted or overlapping address pools.
- Preserve the application truststore by adding the CA to a dedicated
  copy; use an isolated application DB and new partner associations.
- Keep distinct issuer/admin origins, loopback upstream, exact target
  IDs and protected evidence. A process exit 0 applies only to its
  declared scope.

## 6. Residual admission gates (not part of engineering closure)

| Required before live admission | Responsible role (recommended) |
| --- | --- |
| Actual environment inventory, approved DNS/IP/ports, Linux host, network isolation and PKI/renewal/revocation policy | Infrastructure / security |
| DBA approval, actual IAM-only privileges, native DB TLS if selected, backup capacity | DBA / infrastructure |
| Exact target dry-run review and controlled installation/finalization on STAGING, including Caddy remote-source negative tests | IAM operator / security |
| Runtime signing, issuer/audience/scope, mTLS and application partner identity/revocation/ownership checks | IAM / application / security |
| Encrypted offsite copies, retention, monitored timer and restore rehearsal including revocation reconciliation, accepted RPO/RTO | Operations / DBA / security |
| Version-specific migration and rollback rehearsal before any candidate upgrade | IAM / DBA / change authority |
| STAGING acceptance and separate documented PRODUCTION GO | Authorized change authority |

**Conclusion:** no further LOCAL lab replay is required for documentary
closure of the demonstrated scope. Runtime admissions and functional
disaster recovery remain distinct operational decisions. See
[KCI08 handover](KCI08_HANDOFF.md).
