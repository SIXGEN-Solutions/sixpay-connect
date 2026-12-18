# Keycloak operations

Initial operational interface. Only `verify` is implemented in this release.
The remaining operations fail closed, including all resets. No production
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
Only GET requests are issued; no token acquisition, IAM bootstrap, Compose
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
| 0 | PLAN_ONLY or VERIFIED for this limited scope; read the result label |
| 2 | Invalid input, blocked/unimplemented operation, unavailable dependency, communication or representation failure; argparse also uses 2 |
| 3 | Observed check nonconformity |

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
