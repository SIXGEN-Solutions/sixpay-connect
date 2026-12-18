# Keycloak operations

Operational interface: `verify`, LOCAL installation preparation (`install`),
and guarded `start`, `stop`, `restart` of previously initialized LOCAL containers.
First deployment and remaining operations fail closed in this CLI, including all resets. No production
admission or external operation is authorized. Preserve all existing labs,
volumes, databases, credentials and recovery copies.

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

STAGING and PRODUCTION accept offline configuration validation only, with
exact private addresses and a recorded approval reference; live execution is
blocked even if these fields are populated. No remote authorization is inferred
from the reference. Remote policy and topology remain to be qualified.

| Exit | Meaning |
|---|---|
| 0 | PLAN_ONLY, PREPARED, STOPPED, ALREADY_STOPPED or VERIFIED for the reported scope |
| 2 | Invalid input, blocked/unimplemented operation, unavailable dependency, communication or representation failure; argparse also uses 2 |
| 3 | Observed check nonconformity |
| 4 | Docker mutation attempted or outcome uncertain; inspect before retry |

`NOT_RUN` explicitly lists checks outside this release: PostgreSQL identity
and TLS, Caddy service state, administrator privileges/login, token signature,
backup, backend and remote isolation. No GO production can follow from this
verification. See `KCI06_OPERATING_POLICY.md` for approved policy and
`KCI07_HANDOFF.md` for the remaining operations and admission evidence.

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
STAGING and PRODUCTION lifecycle commands (including dry-run) are blocked.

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
