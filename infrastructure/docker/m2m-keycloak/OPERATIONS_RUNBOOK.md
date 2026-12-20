# Keycloak operations

For the final KCI08 evidence and limits, see
[KCI08 qualification](KCI08_QUALIFICATION_REPORT.md) and
[operational handover](KCI08_HANDOFF.md). For Linux deployment inputs,
permissions and scheduled backups, use the [Linux kit](config/linux/README.md).

Operational interface: `install`, `initialize`, `verify`, `start`, `stop`,
`restart` and the separate `keycloak_finalize.py` on explicit LOCAL, STAGING
or PRODUCTION profiles (see F02 below). F03 extends backup, isolated SQL
restore, upgrade preparation and isolated SQL rollback to all three profiles;
reset remains disposable LOCAL only. No production admission or external
operation is authorized by this document. Preserve existing labs, volumes,
databases, credentials and recovery copies.

## Prerequisites and configuration

Run from `infrastructure/docker/m2m-keycloak` with Python 3.9+ and Docker CLI.
The LOCAL live verifier is intended for the production-mode KCI-06 topology
with Keycloak published only on loopback and native Caddy on the canonical
HTTPS origin. Both IAM origins must resolve exclusively to loopback. The
Docker context must be explicitly selected and use one of the supported local
Docker Engine/Desktop socket endpoints. Verify the context independently
before use; a local socket is not proof of infrastructure ownership.

Copy `config/kci06/ops.local.example.json` to a protected directory outside
Git. Set `docker_context` to the actual local Docker context and `ca_file` to
the absolute path of the existing trusted CA PEM file outside Git. Confirm
project name and origins against the actual installation. On Windows use JSON
escaped backslashes or forward slashes. The file contains no credentials;
unknown and duplicate fields are rejected. Do not copy the template unchanged
into another environment. The configuration is not an IAM secret store.

Windows PowerShell (replace the external path with your actual path):

```powershell
py keycloak_ops.py verify --environment local --config $OpsConfig --dry-run
py keycloak_ops.py verify --environment local --config $OpsConfig
```

Linux (use the external configuration path):

```bash
python3 keycloak_ops.py verify --environment local --config "$OPS_CONFIG" --dry-run
python3 keycloak_ops.py verify --environment local --config "$OPS_CONFIG"
```

## Scope and interpretation

Dry-run parses the configuration, validates required values and loads the CA
without Docker or network requests. Live LOCAL verification selects the
explicit Docker context and project, checks exactly one matching container,
qualified image tag, health, loopback-only HTTPS publication and absence of
other published ports; it then checks direct and canonical HTTPS discovery,
canonical issuer/token/JWKS URLs, presence of an advertised RS256 RSA signing
key, and HTTP 403 on canonical `/admin/`, `/admin/realms`, `/health/ready` and
`/metrics`. The HTTP layer reuses `iam_target.py` for pinned DNS resolution,
TLS hostname/chain validation and rejection of implicit proxies and redirects.
For `verify`, only GET requests are issued; no token acquisition, IAM bootstrap, Compose
mutation, payment, PostgreSQL writes or Caddy reload. A healthy container is
not proof of PostgreSQL security or durable identity continuity. Discovery and
JWKS presence are not cryptographic JWT verification. Denial from the current
LOCAL source is not remote source isolation proof. No raw responses or
subprocess output are logged.

STAGING and PRODUCTION use F02 guarded verification and lifecycle admission.
Exact private canonical addresses, an approval reference and the Linux
deployment host are required for live operations. The reference is an
attestation, not an independently authenticated authorization. Runtime policy
and topology still require site-specific qualification.

| Exit | Meaning |
|---|---|
| 0 | PLAN_ONLY, PREPARED, STOPPED, ALREADY_STOPPED or VERIFIED for the reported scope |
| 2 | Invalid input, blocked/unimplemented operation, unavailable dependency, communication or representation failure; argparse also uses 2 |
| 3 | Observed check nonconformity |
| 4 | Docker mutation attempted or outcome uncertain; inspect before retry |

`NOT_RUN` explicitly lists checks outside this release: PostgreSQL identity
and TLS, Caddy service state, administrator privileges/login, token signature,
backup, backend and remote isolation. No GO production can follow from this
verification. See `KCI06_OPERATING_POLICY.md` for approved policy and the
[KCI08 qualification synthesis](KCI08_QUALIFICATION_REPORT.md) for current
qualification limits and remaining admission evidence.

If a check fails, independently inspect the selected target using the existing
installation/runbook procedures. Do not change TLS validation, reset, recreate,
rotate credentials or rerun bootstrap to force a successful result.

## Tests

From this directory:

```bash
python -m unittest discover -s tests -p 'test_keycloak_ops.py' -v
python -m unittest discover -s tests -p 'test_*.py' -v
```

The new tests use offline doubles; they do not qualify runtime Docker, TLS or
remote admission. The live LOCAL check is separate.

## LOCAL lifecycle candidate (KCI07-02A)

This is an incremental delivery, not complete KCI07-02 acceptance. `install`
prepares installation only; it does not create the service. Fresh installation,
actual database readiness and bootstrap/retirement remain separate procedures
in INSTALLATION.md and BOOTSTRAP_KCI03.md. Never start a fresh database without
both approved bootstrap variables, and never reintroduce them after retirement.
The four Compose overlays are unchanged. No `up`, `down`, `rm`, volume
creation/deletion, network creation/deletion or Caddy reload is executed by
these wrappers. A missing image may be pulled; no existing image tag is refreshed.

Use a separate initialized LOCAL lab; no existing KCI-06 or earlier project can
be targeted by these four operations. The naming convention is specific to
this qualification candidate, not a production deployment convention:

- project `sixpay-keycloak-kci07-<suffix>`; use distinct direct and canonical
  HTTPS listener ports, both explicit, neither 443, 8643 nor 9444;
- PostgreSQL container `<project>-postgres`, image `postgres:15`, exclusively
  attached volume `<project>-pgdata` at `/var/lib/postgresql/data`, external
  network `<project>-pg-net`, no published port; use its exact name as DB host;
- external private IAM network `<project>-iam-net`, separate default network;
- unique full Docker IDs of PostgreSQL and Keycloak, selected independently;
- separate database, TLS inputs, Caddy listener, issuer and credentials; never
  duplicate active signing identities or repoint the KCI-06 Caddy listener.

Independently establish network ownership, volume provenance, realm identity,
correct certificates and database privileges/readiness. Naming checks are not
proof of origin or recovery readiness. Require an exclusive operator window;
no concurrent Docker/context/network/Compose changes. `install` requires an
external dotenv, validates the resolved model in memory (never prints secrets),
validates the TLS key/certificate pair, checks local DNS/network prerequisites
and pulls only missing approved image tags. The result is `PREPARED`, not a
running service. `start`, `stop`, `restart` target the verified full existing
container ID directly, deliberately avoiding Compose `up` recreation or
selection of dependencies. Their inputs must have no bootstrap credentials;
`start` cannot initialize a new container. Docker state is checked using actual
configured port bindings even when stopped. Post-mutation failures return 4.
The existing `verify` now additionally checks equality of advertised RSA
signing keys between direct and canonical paths. It does not validate JWTs or
prove UUID/secret continuity across restart. The PostgreSQL readiness probe
is not rerun by these wrappers; actual SQL readiness and identity continuity
are required before final qualification. No automatic retry after uncertainty.
This LOCAL wrapper remains unchanged; STAGING and PRODUCTION use the F02 industrial path below.

PowerShell, from this directory, after selecting independent lab variables:

```powershell
$Common = @('--environment','local','--config',$Kci07OpsConfig,'--postgres-container-id',$PgId)
py keycloak_ops.py install @Common --env-file $PrivateEnv --dry-run
# Only after confirming the isolated target and approving image retrieval:
py keycloak_ops.py install @Common --env-file $PrivateEnv --confirm $Project
# PREPARED does not create a container. Complete initial installation and IAM
# retirement via the separately reviewed existing runbooks before these commands.
$Life = $Common + @('--container-id',$KeycloakId)
py keycloak_ops.py stop @Life --dry-run
py keycloak_ops.py start @Life --dry-run
py keycloak_ops.py restart @Life --dry-run
# Only in an exclusive window on the dedicated initialized lab:
py keycloak_ops.py restart @Life --confirm $Project
```

Run one operation at a time, check its exit code, and independently inspect
identities and state before continuing. Do not use the KCI-06 JSON for live
lifecycle qualification. Existing LOCAL `verify` remains supported for KCI-06.

```bash
python -m unittest discover -s tests -p 'test_keycloak_*.py' -v
python -m unittest discover -s tests -p 'test_*.py' -v
```

## KCI07-03 — Common installation/initialization candidate

The existing `install` remains preparation-only unless `--deploy` is explicitly
provided. New `install --deploy` and `initialize` are fresh-install commands,
never adopt or repair an existing database automatically. Preserve the qualified
KCI07-02 lifecycle command syntax. The new PostgreSQL-native adapter is separate
from the IAM target environment: native database qualification is possible in a
new isolated LOCAL IAM project; F02 generalizes the same adapter for approved
non-LOCAL targets. Native endpoint, private route, approved
PKI, firewall and exact address/host/port must be supplied by the DBA/security
team; do not reuse a live bank database. No database service administration.

Prerequisites (manual/DBA/OS responsibility): approved image tags, dedicated
external networks, existing dedicated empty `keycloakdb` owned by nonprivileged
`keycloak_user`, credentials and CA outside Git, protected filesystem/ACL,
independent Caddy already validated and running with the approved ingress policy,
loopback IAM origins, exclusive operator window, adequate CPU/RAM/disk and
verified host port availability. The native PG bridge must allow egress to the
approved private PostgreSQL endpoint (not `--internal`); the Docker PG bridge
remains dedicated/internal as in KCI07-02. Restrict firewall/egress and `pg_hba.conf`
on native hosts. No public database port. Network names alone are not isolation
proof. On Linux maintain SELinux enforcing and approved file labels; on Windows
verify NTFS ACL and effective container UID/GID. Never use world-readable private
keys or disable TLS verification. CA revocation/renewal requires approved PKI;
LOCAL Schannel best-effort is not a production setting.

### Local PostgreSQL Docker

Use a NEW dedicated KCI07 project, not KCI06 or the initialized KCI07 lifecycle
project. Prepare Caddy/PKI/PostgreSQL manually using INSTALLATION.md and KCI06
runbooks, with matching origins and ports. A protected initial dotenv contains
both bootstrap settings. Prepare a second external dotenv with exactly the same
configuration, except the two bootstrap lines completely removed. Keep both
protected; only the final dotenv may be used after retirement. Dispose of the
obsolete initial credential file through the approved secret handling procedure.

```powershell
$Common = @('--environment','local','--config',$OpsConfig,'--postgres-container-id',$PgId)
py keycloak_ops.py install @Common --env-file $InitialEnv --deploy --dry-run
py keycloak_ops.py install @Common --env-file $InitialEnv --deploy --confirm $Project
# Record the full installed container ID; independently identify master and
# temporary administrator UUIDs from the private admin console/API.
$Init = $Common + @('--container-id',$KeycloakId,'--env-file',$InitialEnv,'--final-env-file',$FinalEnv,'--backup-dir',$ProtectedBackupDir,'--master-id',$MasterId,'--bootstrap-id',$BootstrapId,'--bootstrap-user',$BootstrapUser)
py keycloak_ops.py initialize @Init --dry-run
py keycloak_ops.py initialize @Init --confirm $Project
```

`initialize` requires an interactive terminal. Existing IAM scripts request
credentials and explicit confirmations; do not pipe passwords. It checks the
fresh master and bootstrap identity; generates validated local pre-IAM and
pre-retirement archives; creates/verifies permanent admin and catalogue using
existing scripts; retires bootstrap; recreates only Keycloak from the final
bootstrap-free dotenv; checks IAM IDs, secret continuity (in memory), runtime
TLS/OIDC and creates a post-initialization archive. It prints the new full ID.
Use that ID for lifecycle, not the old ID. If any mutation is uncertain (code 4),
stop and inspect; no automatic retry, cleanup or rollback. Do not replay on an
already initialized lab. Archives include IAM secrets and are not encrypted by
this LOCAL candidate; protect with filesystem permissions, and use the approved
encrypted offsite procedure before production. Archive listing is not a restore.

### KCI08 post-retirement qualification after an interrupted initialize

Docker inspect may retain a bare environment name as an unset marker. The
shared parser treats this as absence, but rejects duplicates and preserves
explicit empty values; actual bootstrap assignments remain forbidden.

If the temporary user was retired and the final container already recreated,
do not replay initialize. Use the current full container ID, final dotenv,
exact prior bootstrap username and an external nonsecret JSON inventory of
independently recorded UUIDs (keys: master, human, realm, client, service and
all five Payment scope names). Run `keycloak_finalize.py --help`; use
`--dry-run` first, then `--confirm <project>` only in the exclusive operator
window. An optional `--backup-dir` writes a verified post-initialization
archive after the checks succeed. No IAM administrative writes or recreation
are performed. F02 applies the same qualification to explicit non-LOCAL targets; historical pre-retirement
secret continuity is NOT_RUN when the original in-memory digest is lost.
Current credential usability and stability within the check do not constitute
historical continuity proof. Do not qualify production or restore from this
result alone.

### Native PostgreSQL adapter (candidate, see F02 for non-LOCAL guard)

Create a separate nonsecret JSON file outside Git using these fields (examples
are placeholders, not approved addresses):

```json
{"host":"pg-iam.example.test","address":"192.168.50.2","port":5432,"ca_file":"/secure/pg-ca.pem","approval_ref":"LAB-APPROVAL"}
```

The private PostgreSQL DNS name must match the server certificate, address must
be the exact approved RFC1918 IPv4 endpoint, and the CA must be external. The
native host is independently operated; no container ID or Docker PG volume is
used. The initial and final dotenv both contain the existing PG variables plus:

```dotenv
KEYCLOAK_PG_HOST=pg-iam.example.test
KEYCLOAK_PG_PORT=5432
KEYCLOAK_PG_ADDRESS=192.168.50.2
KEYCLOAK_PG_CA_FILE=/secure/pg-ca.pem
KEYCLOAK_PG_NETWORK=<dedicated-project>-pg-net
```

Use a dedicated non-internal bridge for the PostgreSQL connection. The CLI adds
`docker-compose.native-postgres.yml` automatically, pins libpq hostaddr and
JVM extra_hosts, requires `verify-full` and a read-only CA mount, and checks
actual probe TLS/endpoint and existing SQL privilege readiness. Native mode
uses the same installation/initialization logic and lifecycle implementation.
Replace `--postgres-container-id $PgId` in `$Common` with
`--native-db-config $NativeDbConfig`; never supply both. Native start/restart
also require `--env-file $FinalEnv` for actual SQL/TLS readiness; native stop
uses the exact existing container ID without connecting to PostgreSQL. Native
configuration and runtime checks do not prove production network isolation,
certificate revocation, offsite recoverability or cross-database denial.

### Validation and reserves

```bash
python -m unittest discover -s tests -p 'test_keycloak_*.py' -v
python -m unittest discover -s tests -p 'test_*.py' -v
```

New deployment/initialization and native adapter require integrated LOCAL
qualification; mocked tests alone are not proof of Docker/Keycloak/PostgreSQL
runtime. Reuse prior KCI07-02V evidence for unchanged legacy lifecycle, with
regression tests. Caddy provisioning, host capacity and SELinux validation,
approved production target admission, backup/restore automation and encrypted
offsite copies are not implemented by this patch. Do not deploy to production.

## Backup and isolated SQL restore (LOCAL examples; see F03 for non-LOCAL)

Use the existing final bootstrap-free dotenv and protected external backup directory.
Keep an exclusive operator window. Windows ACL and encryption remain operator
responsibilities; POSIX owner-only permissions are checked. No automatic deletion,
retention, offsite copy or scheduler is installed. Retain the sole usable recovery
point and pre-upgrade archives until recovery acceptance. The existing common dump
function supplies the manifest, and operational backups add version/duration evidence.

```powershell
$Common = @('--environment','local','--config',$OpsConfig,'--postgres-container-id',$PgId,'--env-file',$FinalEnv,'--backup-dir',$ProtectedBackupDir)
py keycloak_ops.py backup @Common --container-id $KeycloakId --dry-run
py keycloak_ops.py backup @Common --container-id $KeycloakId --confirm $Project
# Optional --backup-phase pre-upgrade
```

For native PostgreSQL replace the container ID option with `--native-db-config`
and the approved external JSON. Restore requires a DIFFERENT dedicated LOCAL project,
a genuinely empty database, no Keycloak container, no other database sessions,
independent network/endpoint ownership and a protected copy of the archive and
manifest (including evidence sidecar when available). Select only trusted archives.
A manifest and checksum do not authenticate untrusted SQL archives. Use an
independently recorded lowercase SHA256. Never reuse a live source database.

```powershell
# $RestoreCommon contains TARGET config, target PG ID (or native JSON),
# target final dotenv and directory holding the trusted archive and manifest.
py keycloak_ops.py restore @RestoreCommon --archive $Archive --archive-sha256 $Sha256 --isolated-restore --dry-run
py keycloak_ops.py restore @RestoreCommon --archive $Archive --archive-sha256 $Sha256 --isolated-restore --confirm $RestoreProject
```

For KCI07-03 post-initialization manifests lacking version evidence, independently
confirm PostgreSQL 15 compatibility and add `--source-pg15-confirmed`. Manual
legacy dumps without JSON manifests are not accepted by this CLI. Pre-IAM and
pre-retirement archives are rejected. Restore uses a single transaction without
clean/create or owner/ACL replay; DBA must prepare ownership and ACL separately.
SQL readback is not full recovery. Keep Keycloak offline until revoked identities,
rotated credentials, bootstrap absence, UUIDs, token continuity and duplicate
signing identity isolation have been reconciled and approved. Code 4 means inspect
before any retry. F03 adds guarded non-LOCAL execution, not production admission.
Daily scheduling, 30-day retention,
encrypted offsite copy, alerting and recovery/RTO qualification remain open.

## KCI07-05/06 — Guarded maintenance candidate

The qualified reference remains Keycloak 26.8.1. `upgrade` validates a newer
version pinned by SHA256, a change reference and compatibility qualification
reference. `--dry-run` is offline. `--prepare-upgrade` explicitly performs only
current-runtime verification and a pre-upgrade backup via KCI07-04; it does not
pull or start the candidate. Actual version change is blocked until an approved
version-specific migration and verifier update (existing IAM checks pin 26.8.1).
References are operator attestations, not independently verified approvals.
Do not infer staging/production admission. Before actual migration require an
independently restored copy, encrypted offsite backup, documented compatibility,
identity baseline and recovery acceptance.

```powershell
$Common = @('--environment','local','--config',$OpsConfig,'--postgres-container-id',$PgId,'--env-file',$FinalEnv,'--backup-dir',$ProtectedBackupDir)
# $Candidate is the exact reviewed quay.io/keycloak/keycloak:VERSION@sha256:DIGEST
$Upgrade = $Common + @('--container-id',$KeycloakId,'--candidate-image',$Candidate,'--change-ref',$ChangeRef,'--qualification-ref',$QualificationRef)
py keycloak_ops.py upgrade @Upgrade --dry-run
# Preparation only, no candidate migration:
py keycloak_ops.py upgrade @Upgrade --prepare-upgrade --maintenance-reviewed --confirm $Project
```

`rollback` reuses the transactional restore path, accepts only a verified
pre-upgrade archive of the qualified reference, requires a DIFFERENT empty
isolated project and no Keycloak container on that target. It never rolls an
image back on migrated data or starts duplicate signing identities. For native
PostgreSQL replace the Docker PG ID with the approved `--native-db-config`.
Use the target's own config, final dotenv, backup directory and DB identity.

```powershell
$Rollback = $TargetCommon + @('--archive',$Archive,'--archive-sha256',$Hash,'--isolated-restore','--change-ref',$ChangeRef)
py keycloak_ops.py rollback @Rollback --dry-run
py keycloak_ops.py rollback @Rollback --maintenance-reviewed --confirm $TargetProject
```

SQL restore is not functional rollback acceptance. Keep target offline pending
reconciliation of post-backup rotations/revocations, functional verification
and explicit recovery approval. Never activate duplicate signing identities.

`reset` is destructive, Docker PostgreSQL only, on a NEW dedicated project
matching `sixpay-keycloak-kci07-disposable-<suffix>` with exact full IDs and
volume `<project>-pgdata`. Existing KCI06/KCI07 projects are excluded. Stop
Keycloak first using its existing lifecycle operation. Exclusive operator window,
protected external backup directory and independent disposable-target approval
are mandatory; no other DB sessions or volume users. The command requires a
separate interactive DELETE confirmation, creates and verifies a backup before
removing exact stopped Keycloak and dedicated PostgreSQL containers/volume.
Networks and backups remain. Native PostgreSQL reset is forbidden. No force,
prune, automatic retry or recreation. After reset, manually provision a new
empty database and follow the fresh install workflow. Exit 4 means uncertainty;
inspect actual state before any further action. Do not execute on existing labs.

```powershell
$Reset = $DisposableCommon + @('--container-id',$DisposableKeycloakId,'--reset-volume',"$DisposableProject-pgdata",'--disposable-reset','--change-ref',$ChangeRef)
py keycloak_ops.py reset @Reset --dry-run
# Only on separately approved disposable laboratory after stopping Keycloak:
py keycloak_ops.py reset @Reset --maintenance-reviewed --confirm $DisposableProject
```

The preceding commands are LOCAL examples. F03 extends preparation and isolated
SQL rollback to non-LOCAL profiles; reset remains LOCAL only. Actual candidate
migration, functional rollback,
reset/rebuild, offsite encryption/retention and target admission are not qualified
by the unit tests. Run the Python suite and applicable repository gates.


## KCI08-HOTFIX-01 — Controlled initialization resume

After an interrupted initialization, never replay blindly.
Inspect the target runtime, IAM identities and existing backups.

The explicit `--resume-permanent-admin-id` option supports
only the master-only state where the original temporary
bootstrap administrator still exists and the permanent
administrator has already been created.

Supply the independently recorded permanent administrator UUID.
The CLI authenticates and verifies the existing administrator
before continuing. It does not recreate that administrator,
reset its password or repair role mappings.

The original master/bootstrap UUID checks, exclusive operator
confirmation, backups, catalogue initialization, retirement,
runtime recreation and continuity checks remain mandatory.

Use the existing initialize arguments with:

```powershell
py keycloak_ops.py initialize @Init --resume-permanent-admin-id $PermanentAdminId --dry-run
py keycloak_ops.py initialize @Init --resume-permanent-admin-id $PermanentAdminId --confirm $Project
```

A dry-run remains offline. Do not use this recovery option
when the dedicated IAM realm already exists or the bootstrap
administrator has been retired.

Any uncertain mutation requires independent inspection.
This hotfix does not itself authorize remote environments; see F02 for guarded admission.

## KCI08-F01 — Common target and endpoint policy (offline admission only)

The operational configuration retains its existing eight fields. For STAGING
and PRODUCTION, run the operational workflow on the Keycloak Docker
host; do not disguise the deployment as LOCAL. The direct Keycloak HTTPS
origin must use a loopback address or a DNS name resolving only to loopback.
The canonical ingress must use a distinct hostname resolving only to the
approved exact RFC1918/ULA addresses from the operator host. Distinct names
are necessary because the two endpoint policies require disjoint DNS results.
The external CA file must contain the approved trust anchors for both
endpoints. Certificate hostname verification, connection-time DNS checks,
numeric socket pinning and proxy/redirect denial apply to each endpoint.

Illustrative configuration (replace every site-specific value before use):

```json
{
  "environment": "staging",
  "compose_project": "sixpay-keycloak-staging",
  "docker_context": "default",
  "direct_origin": "https://iam-direct.staging.example.invalid:8443",
  "issuer_origin": "https://iam.staging.example.invalid",
  "ca_file": "/secure/iam/approved-ca-bundle.pem",
  "allowed_addresses": ["10.20.30.40"],
  "approval_ref": "CHANGE-REFERENCE"
}
```

`allowed_addresses` describes canonical ingress from the operating host, not
the direct loopback transport. A public-facing ingress requires independent
external reachability and isolation qualification; the operator-side policy
still requires approved private DNS results. An approval reference is an
operator attestation, not an independently authenticated change record.

F01 introduced the internal on-host-direct policy, exposed explicitly in F02. Existing explicit remote IAM script policies remain
unchanged. The internal policy preserves the real deployment environment,
remote approval, expected master UUID and reviewed dry-run requirements for
writes. Its canonical DNS preflight does not prove remote access isolation or
authorize a write. F02 supersedes the F01 execution block for installation, initialization,
finalization and lifecycle. F03 subsequently extends backup, isolated restore,
upgrade preparation and isolated rollback. LOCAL configuration and disposable
reset restrictions remain unchanged.

## KCI08-F02 — Environment-independent installation, initialization and lifecycle

The same Python entry points and IAM policies are used for all three profiles.
Non-LOCAL is an explicit deployment profile, not a remote Docker connection.
F02 does not provision Caddy, PKI, PostgreSQL, networks, application truststores
or external approvals. These are reviewed deployment inputs. Run live
non-LOCAL commands on the Linux Docker host with its local Unix socket.

- Dedicated project: `sixpay-keycloak-staging` or `sixpay-keycloak-production`
  (an optional dedicated suffix is supported); no cross-profile project reuse.
- Use the external JSON fields from F01 and a distinct loopback direct DNS
  name. The canonical origin may use standard HTTPS 443; the direct listener
  must use a separate explicit non-443 port. Set `KEYCLOAK_PRIVATE_IAM_ALIAS`
  to the direct DNS hostname for the container network; the existing LOCAL
  default is unchanged. Configure backend private DNS/port independently.
- The private administration HTTPS origin must differ from direct and
  canonical authorities. Set Caddy's actual trusted source(s) as exact
  private/loopback addresses (or /32, /128), not network-wide CIDRs.
- Protect dotenv files outside Git: operator-owned, mode 0600 or stricter.
  Preload reviewed Keycloak and PostgreSQL images: non-LOCAL does not pull
  missing tags automatically. The existing image/version checks do not
  independently attest registry provenance.
- Choose either the full dedicated Docker PostgreSQL container ID (internal
  local bridge, dedicated volume, no published PostgreSQL port) or approved
  native PostgreSQL JSON (pinned RFC1918 address and verify-full TLS).
- Mutating or preparation commands and finalization require the operator to
  review a successful dry-run for the same target, pass `--dry-run-confirmed`
  and explicitly confirm the exact project. The flag is a human attestation,
  not a signed plan or automatic change approval. Standalone read-only
  `verify` needs the exact full Keycloak container ID for non-LOCAL live use.
- IAM subprocesses retain the true environment, approval, exact canonical
  addresses, expected master UUID and explicit on-host-direct transport.
  Apply stages additionally retain reviewed dry-run and interactive target
  confirmation; verify stages never receive apply-only options.
- Non-LOCAL start/restart use the final dotenv (without bootstrap credentials),
  compare the selected runtime and repeat actual database readiness before
  changing state. Stop selects only the exact pre-existing container and
  dedicated database target; no recreation. Initialization alone recreates
  Keycloak after retiring bootstrap to remove its credentials.
- Finalization rechecks exact recorded IAM UUIDs, current credentials and
  bootstrap absence, with optional protected archive. It is not an admission
  to production or a reconstruction of lost historical secret continuity.

Linux command pattern (variables must come from approved external inputs,
not defaults or another lab; choose just one database strategy):

```bash
common=(--environment "$IAM_ENV" --config "$OPS_CONFIG")
db=(--postgres-container-id "$PG_ID")
# Alternative: db=(--native-db-config "$NATIVE_DB_CONFIG")
python3 keycloak_ops.py install "${common[@]}" "${db[@]}" --env-file "$INITIAL_ENV" --deploy --dry-run
# After reviewing this exact plan and obtaining external approval:
python3 keycloak_ops.py install "${common[@]}" "${db[@]}" --env-file "$INITIAL_ENV" --deploy --dry-run-confirmed --confirm "$PROJECT"
# Record installed full KC_ID, master UUID and bootstrap user UUID independently.
init=(--container-id "$KC_ID" --env-file "$INITIAL_ENV" --final-env-file "$FINAL_ENV" --backup-dir "$BACKUP_DIR" --master-id "$MASTER_ID" --bootstrap-id "$BOOTSTRAP_ID" --bootstrap-user "$BOOTSTRAP_USER")
python3 keycloak_ops.py initialize "${common[@]}" "${db[@]}" "${init[@]}" --dry-run
python3 keycloak_ops.py initialize "${common[@]}" "${db[@]}" "${init[@]}" --dry-run-confirmed --confirm "$PROJECT"
# Record NEW_CONTAINER_ID after successful initialization; do not reuse old KC_ID.
python3 keycloak_ops.py verify "${common[@]}" --container-id "$KC_ID"
python3 keycloak_ops.py restart "${common[@]}" "${db[@]}" --container-id "$KC_ID" --env-file "$FINAL_ENV" --dry-run
python3 keycloak_ops.py restart "${common[@]}" "${db[@]}" --container-id "$KC_ID" --env-file "$FINAL_ENV" --dry-run-confirmed --confirm "$PROJECT"
# start uses the same final dotenv; stop omits --env-file; each requires its own reviewed dry-run.
finish=(--container-id "$KC_ID" --env-file "$FINAL_ENV" --expected-ids "$IAM_IDS" --bootstrap-user "$BOOTSTRAP_USER")
python3 keycloak_finalize.py "${common[@]}" "${db[@]}" "${finish[@]}" --dry-run
python3 keycloak_finalize.py "${common[@]}" "${db[@]}" "${finish[@]}" --dry-run-confirmed --confirm "$PROJECT"
```

Example commands do not substitute for an independently approved exclusive
operator window, protected backups, verification of the actual target and
recorded evidence. Never deliberately bypass TLS or restart/reinitialize an
uncertain target. Backup/restore/upgrade/rollback use the F03 safeguards below. Production runtime, partner proof, external isolation,
offsite encryption and recovery acceptance remain outside F02 unit evidence.

Targeted gate: `python3 -m unittest discover -s tests -p 'test_kci08_multi_environment.py' -v`.
Then execute the full Python suite, repository hygiene and git diff checks.

## KCI08-F03 — Environment-aware recovery and maintenance

The same commands and PostgreSQL adapters now apply to LOCAL, STAGING and
PRODUCTION. For non-LOCAL use the F01/F02 project namespace, approved external
target JSON, Linux deployment host with its local Docker Unix socket, final
bootstrap-free dotenv, approved preloaded images and protected external archive
directory. Choose the exact dedicated Docker PostgreSQL container ID or the
approved native PostgreSQL configuration (pinned address, verify-full TLS).
No database, network, volume or Keycloak deployment is provisioned by F03.

### Admission and archive provenance

- Non-LOCAL commands require a successful reviewed offline dry-run, the
  `--dry-run-confirmed` attestation and `--confirm` with the exact target
  project. Upgrade preparation and rollback additionally retain
  `--maintenance-reviewed` and the existing maintenance change reference;
  preparation also requires the candidate compatibility qualification reference.
  These are operator attestations, not independently authenticated approvals.
- Backup selects a healthy exact Keycloak container ID, compares its runtime
  with the final Compose model and checks actual PostgreSQL readiness. Dumps
  are custom-format archives with a verified catalog, SHA256, restricted
  manifest and a separate PostgreSQL version/duration evidence file.
- Restore and rollback require a DIFFERENT project in the SAME deployment
  environment. Non-LOCAL requires `--source-project` with the independently
  recorded archive source project; it must match the manifest and not the
  selected target. LOCAL may supply this option but existing LOCAL syntax
  remains valid. Cross-environment restores and unapproved archives are
  rejected. Select only trusted archives: a manifest and hash do not
  authenticate SQL contents, provenance or signing keys by themselves.
- Preserve the original archive, manifest and version evidence sidecar in the
  target's protected directory; obtain the expected SHA256 independently.
  If source version evidence is missing (older initialization archives),
  independently verify PostgreSQL 15 compatibility and use the existing
  `--source-pg15-confirmed` attestation. Invalid evidence cannot be overridden.
  Non-LOCAL planning validates source evidence offline; actual target
  PostgreSQL version must be at least the recorded source version.
- Restore targets must have no Keycloak container, an independently approved
  dedicated empty IAM database, no other sessions and an exclusive operator
  window. Recheck before SQL restore. Restore uses one transaction, no
  clean/create, no owner or ACL replay. Never restore into the running source
  database. Isolation of a native database is an independent DBA/host/network
  approval, not established by its name or an attestation alone.
- Rollback accepts only a verified pre-upgrade archive of the qualified
  reference version. Recheck its phase immediately before the SQL restore
  path. SQL restore does not start Keycloak, switch DNS, roll back an image
  or establish functional recovery. Never start duplicate active signing
  identities. Reconcile revoked identities, rotated credentials, UUIDs,
  partner access and issuer/signing keys before independent recovery approval.
- Upgrade is **preparation only**: candidate version and immutable digest are
  validated, current runtime and exact identity checked and a pre-upgrade
  archive generated. No candidate image pull, start, migration or version
  change. A version-specific approved migration procedure and qualification
  are still required.
- Reset remains disposable LOCAL only, with unchanged exact-ID, backup,
  interactive deletion and exclusive-volume guards. No remote reset option.

### Linux command patterns (STAGING or PRODUCTION)

Use actual reviewed values from the selected environment, not a laboratory
default. For each command, review the plan and obtain external approval before
the live invocation.

```bash
source_common=(--environment "$IAM_ENV" --config "$OPS_CONFIG" --env-file "$FINAL_ENV" --backup-dir "$BACKUP_DIR")
source_db=(--postgres-container-id "$PG_ID")
# Alternative: source_db=(--native-db-config "$NATIVE_DB_CONFIG")
python3 keycloak_ops.py backup "${source_common[@]}" "${source_db[@]}" --container-id "$KC_ID" --dry-run
python3 keycloak_ops.py backup "${source_common[@]}" "${source_db[@]}" --container-id "$KC_ID" --dry-run-confirmed --confirm "$PROJECT"

upgrade=(--container-id "$KC_ID" --candidate-image "$CANDIDATE_IMAGE" --change-ref "$CHANGE_REF" --qualification-ref "$QUALIFICATION_REF" --prepare-upgrade)
python3 keycloak_ops.py upgrade "${source_common[@]}" "${source_db[@]}" "${upgrade[@]}" --dry-run
python3 keycloak_ops.py upgrade "${source_common[@]}" "${source_db[@]}" "${upgrade[@]}" --dry-run-confirmed --maintenance-reviewed --confirm "$PROJECT"
```

For isolated restore or rollback, **switch all target inputs**, not just the
project name; never pass the source database ID or native DB configuration.
Use the appropriate trusted archive for each operation (pre-upgrade for rollback).

```bash
target_common=(--environment "$IAM_ENV" --config "$RESTORE_OPS_CONFIG" --env-file "$RESTORE_FINAL_ENV" --backup-dir "$RESTORE_BACKUP_DIR")
target_db=(--postgres-container-id "$RESTORE_PG_ID")
# Alternative: target_db=(--native-db-config "$RESTORE_NATIVE_DB_CONFIG")
restore=(--source-project "$PROJECT" --archive "$RESTORE_ARCHIVE" --archive-sha256 "$ARCHIVE_SHA256" --isolated-restore)
python3 keycloak_ops.py restore "${target_common[@]}" "${target_db[@]}" "${restore[@]}" --dry-run
python3 keycloak_ops.py restore "${target_common[@]}" "${target_db[@]}" "${restore[@]}" --dry-run-confirmed --confirm "$RESTORE_PROJECT"

# Set PRE_UPGRADE_ARCHIVE and PRE_UPGRADE_SHA256 to the independently verified pre-upgrade archive.
# Use a separate fresh empty rollback target; do not reuse the already restored database.
rollback_common=(--environment "$IAM_ENV" --config "$ROLLBACK_OPS_CONFIG" --env-file "$ROLLBACK_FINAL_ENV" --backup-dir "$ROLLBACK_BACKUP_DIR")
rollback_db=(--postgres-container-id "$ROLLBACK_PG_ID")
# Alternative: rollback_db=(--native-db-config "$ROLLBACK_NATIVE_DB_CONFIG")
rollback=(--source-project "$PROJECT" --archive "$PRE_UPGRADE_ARCHIVE" --archive-sha256 "$PRE_UPGRADE_SHA256" --isolated-restore --change-ref "$ROLLBACK_CHANGE_REF")
python3 keycloak_ops.py rollback "${rollback_common[@]}" "${rollback_db[@]}" "${rollback[@]}" --dry-run
python3 keycloak_ops.py rollback "${rollback_common[@]}" "${rollback_db[@]}" "${rollback[@]}" --dry-run-confirmed --maintenance-reviewed --confirm "$ROLLBACK_PROJECT"
```

Exit 4 indicates an attempted restore with unknown outcome or failed readback.
Inspect and reconcile before doing anything else; do not automatically retry.
The commands leave the restored database isolated with Keycloak offline.
Encryption at rest, offsite copy, scheduling, retention, alerting, RTO/RPO,
functional recovery and production admission remain external/not qualified
by this implementation. No archive or secret belongs in Git.

Gate: `python3 -m unittest discover -s tests -p 'test_kci08_recovery_profiles.py' -v`.
Then run all Keycloak Python tests and project repository hygiene/diff checks.

## KCI08-F04 — Linux operating kit

Use [config/linux/README.md](config/linux/README.md) for the external
LOCAL/STAGING/PRODUCTION examples, Docker/native PostgreSQL dotenv templates,
Caddy site fragment, Linux permission audit and systemd backup service/timer.
The examples contain no credentials or approved live endpoints. Provision
and validate site-specific values independently; never use LOCAL to bypass
non-LOCAL checks.

The scheduled adapter `keycloak_backup_job.py` delegates only to the existing
operational backup CLI; it requires a protected reviewed plan, rejects drift
and uses a nonblocking directory lock. Scheduling is provided as opt-in
systemd templates, not activated by this implementation. The timer cannot
replace an approved maintenance window or cross-host coordination. Archive
retention/deletion, encryption, offsite replication, monitoring integrations,
functional recovery, RPO/RTO acceptance and production admission remain
external gates. Run `test_kci08_linux_kit.py` and the full Python suite,
then repository hygiene and Git diff checks.

## KCI08-F05 — Cross-layer policy qualification

Run from `infrastructure/docker/m2m-keycloak`:

```sh
python3 -m unittest discover -s tests -p 'test_kci08_qualification.py' -v
python3 -m unittest discover -s tests -p 'test_*.py'
```

This matrix supplements F01–F04 rather than replacing their unit tests. The CLI
entry points, JSON parsers, CA loading, file checks, admission guards and
archive provenance checks are real; all external process and socket access is
forbidden by the tests. Inputs are synthetic and are created outside Git.

| Qualification gate | LOCAL | STAGING | PRODUCTION |
| --- | --- | --- | --- |
| Install, initialize, finalize, start, stop, restart and verify plans | offline | offline | offline |
| Docker PostgreSQL and native PostgreSQL strategy selection | offline | offline | offline |
| Backup, restore, upgrade preparation and rollback plans | offline | offline | offline |
| Missing live review, wrong project confirmation and cross-profile configuration | existing LOCAL rules | reject | reject |
| Incorrect archive provenance, phase, digest or PG version | existing LOCAL rules | reject | reject |
| Reset | disposable Docker plan only | reject | reject |
| Actual candidate upgrade | blocked | blocked | blocked |
| Linux scheduled backup plan and restricted file checks | F04 suite | offline | offline |

On Linux the F05 scheduled-backup test uses real file ownership and modes and
the real backup CLI in dry-run mode. It rejects unreviewed and changed plans.
On Windows this test is explicitly skipped; execute the targeted suite on a
native Linux filesystem (for WSL, use Linux-native temporary files). The
Windows suite is not sufficient evidence of Linux permissions.

Record the executed revision, commands, exit codes, skipped tests and
environment; keep operational evidence outside Git. A synthetic archive is
not a PostgreSQL backup, and a synthetic CA is not operational trust material.
The tests assert CLI admission and no external process or network activity;
they do not establish any live environment's readiness.

**Separate deployment admission (NOT_RUN by F05):** on the actual Linux host,
use independently approved environment configuration, pinned addresses and
change references; audit file/ACL permissions and actual service access, then
validate Caddy/Keycloak TLS, discovery, JWKS, denied administrative paths,
database readiness and network isolation. Demonstrate permanent administrator
and technical/partner credential continuity, actual backup and isolated
functional recovery with revocation reconciliation, operational monitoring,
encrypted offsite copies, retention and agreed RPO/RTO. Do not activate a
duplicate signing identity. Independently approve STAGING before PRODUCTION;
no real environment is admitted by offline tests or this matrix.

## Explicit native PostgreSQL profile (IAM-01)

The existing eight-field operations JSON and default images (Keycloak 26.8.1,
PostgreSQL 15) are unchanged. For an independently approved Linux STAGING or
PRODUCTION native deployment, supply the optional `native_profile` object.
It selects the extra `docker-compose.native-profile.yml` overlay only through
`keycloak_ops.py` and `keycloak_finalize.py`; it never alters a PostgreSQL server.
The native database JSON and DB isolation, backup, TLS, runtime and UUID guards
still apply. No automatic image upgrade, database creation, credential rotation,
network creation or foreign Compose adoption is performed.

Sandbox values documented for VM-01/VM-02 (verify actual image, DNS and CA before
execution; paths below are proposed protected file locations unless independently
confirmed; approval reference must be replaced):

```json
{
  "environment": "staging",
  "compose_project": "sixpay-keycloak-staging",
  "docker_context": "default",
  "direct_origin": "https://iam-sandbox.laregionalebank.com:8643",
  "issuer_origin": "https://iam-sandbox.laregionalebank.com",
  "ca_file": "/opt/sixpay/certificates/keycloak/iam-trust-bundle.pem",
  "allowed_addresses": ["192.168.0.78"],
  "approval_ref": "REPLACE-WITH-APPROVED-CHANGE",
  "native_profile": {
    "keycloak_image": "quay.io/keycloak/keycloak:26.8.2-3",
    "postgres_major": 16,
    "database": "sixpay_keycloakdb",
    "username": "keycloak_app",
    "direct_loopback": true
  }
}
```

Use a bundle validating both the Caddy and Keycloak certificates. The direct
transport pins TCP to 127.0.0.1:8643 while retaining the FQDN in TLS SNI, hostname
verification and HTTP authority. Canonical HTTPS on port 443 still resolves only
to independently approved private addresses. This mode is not enabled in the
legacy profile. Do not put the public issuer hostname in a Docker network alias.

Native PostgreSQL configuration:

```json
{
  "host": "pg-sixpay-sandbox.laregionalesa.lan",
  "address": "192.168.0.79",
  "port": 5432,
  "ca_file": "/opt/sixpay/certificates/keycloak/postgresql-ca.pem",
  "approval_ref": "REPLACE-WITH-APPROVED-CHANGE"
}
```

Additional values in the private managed dotenv (in addition to the existing
native final/initial fields):

```dotenv
KEYCLOAK_IMAGE=quay.io/keycloak/keycloak:26.8.2-3
KEYCLOAK_PG_CLIENT_IMAGE=postgres:16
KEYCLOAK_DB_NAME=sixpay_keycloakdb
KEYCLOAK_DB_USER=keycloak_app
KEYCLOAK_PRIVATE_IAM_ALIAS=keycloak
```

Set the actual existing SQL password without exposing it; retain mode 0600 and
all SQL privilege checks. The PostgreSQL helper must match the approved server
major (15 or 16); the backup manifest records the selected database and Keycloak
image. PG16 restore requires matching version evidence; the historical
`--source-pg15-confirmed` attestation cannot substitute for this. PostgreSQL and
Keycloak images must be preloaded and independently approved. No candidate is
admitted merely by selecting a profile. Preserve the original database and roles.

### Existing deployment — audit before choosing the orchestration method

`/opt/sixpay/compose/compose-keycloak.yml` may predate the managed profile. Do not
run managed `install --deploy` against a deployed identity database, or managed
`initialize` against an already initialized realm. First use the read-only audit
with independently observed Compose project, configuration, protected dotenv
and native DB JSON. Do not paste rendered Compose output into logs.

```bash
python3 keycloak_existing_audit.py --environment staging \
  --config /opt/sixpay/secrets/keycloak/ops.json \
  --native-db-config /opt/sixpay/secrets/keycloak/native-db.json \
  --compose-file /opt/sixpay/compose/compose-keycloak.yml \
  --env-file /opt/sixpay/secrets/keycloak/keycloak.env \
  --existing-project "$OBSERVED_PROJECT" --dry-run
```

Remove `--dry-run` for the read-only Docker Compose model audit on VM-01.
Exit 0 means the listed **model** checks passed, not runtime admission. Exit 3
means discrepancies must be reviewed; exit 2 means the audit could not finish.
The existing shared `sixpay_access` bridge is not automatically accepted as a
dedicated native DB egress network. If the prepared Compose does not conform,
review its exact model and the current database/IAM state before proposing a
separate controlled adaptation. Never recreate an existing container, start a
second Keycloak against the same database, or weaken TLS to force alignment.
For a conforming managed deployment, use the existing `install`, `initialize`,
`finalize`, `start`, `stop`, `restart` and `backup` sequences in this runbook, with
exact UUIDs and full container ID as required. These code changes do not attest a
live Sandbox or production qualification.

## Existing Sandbox site inventory (IAM-02)

The inventory precedes any decision to adapt the existing installation. It works
before the signed certificates and CA files are available and does not require
an initialized IAM realm. It complements, not replaces, the profile-conformance
audit in IAM-01. No service startup, Docker resource operation, credential change
or database write is performed. No raw Compose model or environment is printed.

On VM-01, run from the repository's Keycloak directory. Use the exact Compose
file and dotenv from the installation; if explicit project naming was used,
add `--project` with that independently observed value. If the original
deployment did not use an explicit dotenv, omit `--env-file`. Do not invent
a project name or change file ownership to make the audit pass.

```bash
sudo python3 keycloak_site_audit.py \
  --compose-file /opt/sixpay/compose/compose-keycloak.yml \
  --env-file /opt/sixpay/secrets/keycloak/keycloak.env \
  --dry-run

sudo python3 keycloak_site_audit.py \
  --compose-file /opt/sixpay/compose/compose-keycloak.yml \
  --env-file /opt/sixpay/secrets/keycloak/keycloak.env
```

Only the known local Docker socket is admitted. The report distinguishes the
resolved Compose model from actual Compose-labelled Keycloak containers. If
the model is missing or cannot resolve, inspect the reported incomplete status
before retrying; do not start anything. `NO_MATCHING_CONTAINER` is not proof
that the database is empty, nor does it detect a manually launched unlabelled
container. Compare the inventory with the actual local running services.
The report contains non-secret infrastructure identifiers and is intended for
the approved project team only; inspect it before sharing.

Check for an unlabelled instance using the documented local image, and check
the native Caddy service without opening its configuration or keys:

```bash
sudo docker --context default ps -a --filter ancestor=quay.io/keycloak/keycloak:26.8.2-3 --format '{{.ID}} {{.Names}} {{.Status}}'
sudo systemctl is-active caddy
sudo ss -lnt '( sport = :443 or sport = :8643 or sport = :9444 )'
```

On VM-02, use the existing DBA identity and the native PostgreSQL instance
already selected for SIXPAY (5432, not the Regional 5433 instance).
From the repository's Keycloak directory, execute:

```bash
sudo -u postgres psql -X -p 5432 -d sixpay_keycloakdb \
  -v ON_ERROR_STOP=1 -f - < scripts/audit_native_keycloak.sql
```

The SQL transaction is read-only; it rejects another database name, reports
PostgreSQL major and SSL configuration, role/owner checks, table count and
aggregate IAM identity presence only. It does not prove actual privileges,
credentials, current bootstrap status or token issuance. A zero remote session
count does not prove a TLS failure; Keycloak may simply not be running.

Decision following the audit:

- No matching container and no IAM tables: evaluate the managed installation
  against the existing native database and existing site topology; preserve
  database, role and credentials.
- Existing master only: preserve master and its UUID. Inspect the administrator
  state and use a controlled initialization/resume path where applicable.
- Existing sixpay-m2m or permanent administrator: never replay initialization
  blindly; reconcile the inventory with the existing verifier and required
  identity evidence.
- Shared network, different Compose project, full JDBC URL or different TLS
  mount layout: record the precise differences and prepare only the changes
  justified by the observed site. No automatic adoption, network migration,
  change of database identity, container recreation or image replacement.

Exit 0 from the inventory means the report was generated, not that runtime
security or deployment admission was established. Exit 2 means the report was
incomplete or blocked. Obtain and review the actual VM-01 and VM-02 results
before writing an adaptation to the site Compose. Do not start duplicate
Keycloak instances against the same IAM database.
