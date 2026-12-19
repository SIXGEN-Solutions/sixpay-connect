# Persistent Keycloak installation

> For the current environment-aware industrial installation, initialization
> and finalization, use [OPERATIONS_RUNBOOK.md](OPERATIONS_RUNBOOK.md) and
> the [Linux kit](config/linux/README.md). The foundational Compose
> examples below are retained for their explicitly identified laboratory
> topologies, not as production deployment commands. See
> [KCI08 qualification](KCI08_QUALIFICATION_REPORT.md) for the scope
> of actual evidence and the remaining site admission conditions.

This is the infrastructure-only installation for SIXPAY M2M. Keycloak 26.8.1
and PostgreSQL 15 follow the existing repository baseline. The historical
`docker-compose.yml`, realm, runbooks and validation tools remain unchanged.
The new common file is deliberately named `docker-compose.common.yml` to
prevent an implicit `docker compose up` from recreating the historical lab.

## Safety and prerequisites

Docker Engine/Desktop with Compose v2 (`up --wait` supported). Run commands
from `infrastructure/docker/m2m-keycloak`. Choose exactly one of the documented
combinations. Always use the explicit project name and file list, including for
stop, restart and remove operations. Do not combine H2 and PostgreSQL or local
and production overlays. Do not use `down -v`. Do not attach the new Keycloak
instance to the historical lab's business identity database for qualification.
No migration of historical H2 data is performed. Use separate fresh test
fixtures; preserve the existing container and incident evidence.

Copy the selected `config/*/.env.example` to the corresponding `.env.kci-*`
file in this directory. The latter is ignored by the root .gitignore. Fill
strong, independent private values; use single quotes in Compose dotenv files
when literal dollar signs are needed. Restrict access to these files and to
Docker itself. Environment credentials can be read by privileged Docker
operators. Never publish rendered `docker compose config`, container inspect
output, raw tokens or secrets. Use `config --quiet` for validation. Environment
variables exported in the shell take precedence over dotenv values; clear
conflicting values before running. No Vault dependency or rotation changes.

## Bootstrap credential lifecycle (KCI-03-HF02)

For a fresh instance, supply both bootstrap admin variables with nonempty
values before the first startup. Compose now permits both to be absent or empty
for an already initialized instance; readiness alone does not prove that a fresh
instance has an administrator. Never start a fresh instance without the pair.
Do not set only one of the two variables. Follow BOOTSTRAP_KCI03.md to establish
and independently verify a permanent administrator, verify the technical account
where applicable, and retire the temporary account explicitly by its UUID and
native temporary marker. Keep an independently verified recovery procedure and
backup; do not reset a volume or database. After successful retirement remove
both bootstrap values from the private dotenv file and clear any corresponding
shell environment overrides. Validate with `config --quiet`, then recreate only
the selected persistent qualification project and confirm permanent login,
unchanged UUIDs, absence of the temporary user and technical authentication
where applicable. Keep all database and local test-client credentials intact.
The historical Compose is unchanged. No production authorization is implied.

## Local H2 (persistent)

PowerShell: `Copy-Item config/h2/.env.example .env.kci-h2`.
Linux: `cp config/h2/.env.example .env.kci-h2` (only if absent).
Fill values, then use:

```sh
docker compose -p sixpay-keycloak-h2 --env-file .env.kci-h2 -f docker-compose.common.yml -f docker-compose.h2.yml -f docker-compose.local.yml config --quiet
docker compose -p sixpay-keycloak-h2 --env-file .env.kci-h2 -f docker-compose.common.yml -f docker-compose.h2.yml -f docker-compose.local.yml up -d --wait --wait-timeout 420
```

Admin console: http://localhost:8181/admin (default). Realm: `sixpay-m2m-local`.
The project-scoped named volume stores Keycloak data under `/opt/keycloak/data`.
The fixture import is read-only and is only applied to a missing realm.
Changing dotenv secrets does not update existing Keycloak credentials.
For a disposable qualification instance, record the realm/client UUID and a
non-secret test marker, then run the same command with `up -d --force-recreate
--wait --wait-timeout 420`; verify they persist and the existing test credential
still works. Do not recreate the historical lab. Stop with the same project and
file arguments and `stop` (or `down` without `-v` for the new instance only).

## Shared PostgreSQL preparation (local and production)

Use the existing PostgreSQL server, not a second PostgreSQL server. `keycloakdb`
and `keycloak_user` are reserved for IAM; the backend database/schema are not
changed. Each environment must have its own PostgreSQL server (or an explicitly
approved separate database boundary); **never point local and production at the
same keycloakdb**. The external network must exist and the PostgreSQL server
must already be running with a resolvable alias on it. In the existing local
SIXPAY Compose, the project is `sixpay-connect`, the network normally
`sixpay-connect_default`, and the service alias `postgres`. Verify your actual
network/container; production names are not assumed. For a fresh local server,
from the parent directory use its existing `docker-compose.yml` and reviewed
.env, start only `postgres`, and wait until healthy before preparing IAM
(`docker compose up -d --wait postgres` on a confirmed fresh local instance).
Do not recreate or alter an existing business database container or volume.

A DBA must confirm the target cluster, reserve the names and review any existing
role/database, including ownership and data provenance. Run the supplied psql
script on the `postgres` maintenance database. For the observed local Compose
(default container `staging-postgres`, default bootstrap role `sixpay_user`),
after confirming these values, examples from this directory:

PowerShell:

```powershell
Get-Content -Raw scripts/prepare-keycloak-db.sql | docker exec -i staging-postgres psql -X -U sixpay_user -d postgres -v ON_ERROR_STOP=1
```

Linux:

```sh
docker exec -i staging-postgres psql -X -U sixpay_user -d postgres -v ON_ERROR_STOP=1 < scripts/prepare-keycloak-db.sql
```

The production DBA must use their authorized maintenance identity, not assume
`sixpay_user` is a DBA. The script creates the role and database only if missing,
refuses unexpected ownership and role settings and never drops anything. It
applies initial ACLs only to a newly created database. It does not change an
existing role password, nor repair an existing database. Run exclusively (no
competing DBA operations); `CREATE DATABASE` cannot be transactional, so if
interrupted, inspect the dedicated objects before continuing. Do not delete or
reset data to resolve a conflict.

For a newly created role, set its password interactively using psql `\password
keycloak_user` in an authorized terminal (e.g. `docker exec -it staging-postgres
psql -X -U sixpay_user -d postgres` locally). Use the same password in the private
Keycloak dotenv file. Re-running SQL must not rotate the password. Existing role
credentials are adopted manually. Check that the role has no cross-database
business privileges. PostgreSQL database CONNECT is granted to PUBLIC by default;
separate databases alone do not prove access isolation. The DBA must qualify
pg_hba/ACL rules so the IAM identity cannot access business data, and restrict
other non-DBA identities from IAM. Do not revoke business grants automatically.
The local Compose bootstrap user may itself be a superuser; production must use
reviewed least-privilege roles. This is a production admission condition.

## Local PostgreSQL

Copy `config/postgres/.env.example` to `.env.kci-pg-local` and fill values. Do
not overwrite existing dotenv files. Run:

```sh
docker compose -p sixpay-keycloak-pg-local --env-file .env.kci-pg-local -f docker-compose.common.yml -f docker-compose.postgres.yml -f docker-compose.local.yml config --quiet
docker compose -p sixpay-keycloak-pg-local --env-file .env.kci-pg-local -f docker-compose.common.yml -f docker-compose.postgres.yml -f docker-compose.local.yml up -d --wait --wait-timeout 420
```

The short-lived `postgres-ready` service authenticates with the IAM role and
checks the database, role and schema privileges before Keycloak starts. It
uses PostgreSQL 15 client tools; it does not launch a PostgreSQL server.
Keycloak creates its own tables in `keycloakdb.public`; no Flyway change.
The local console uses port 8182 by default. Repeat the same project/file list
with `ps -a` to see the completed probe and healthy Keycloak. On credential or
network failure, correct the configuration, then explicitly recreate the probe
and start again; never restart or reset the database to bypass a failure.
For persistence proof, recreate Keycloak only on the new qualification project
and check the same realm/client UUID and token acquisition. To repeat readiness
checks after configuration changes, recreate the probe and Keycloak together
with `up -d --force-recreate --wait --wait-timeout 420` on this project only.

## PostgreSQL production-mode candidate (direct TLS)

This is a private qualification configuration, NOT authorization for public
production deployment or production M2M operations. Do not use the local realm,
client, secrets or H2. Prepare a separate approved PostgreSQL environment as
above. Copy `config/production/.env.example` to `.env.kci-pg-prod`. Fill the
network, host, password, HTTPS URL and absolute PEM file paths; a fresh database
also requires both bootstrap admin values. For local qualification choose a
trusted certificate with matching DNS SAN (or IP SAN if using an IP); the URL
must include the actual external port if nonstandard. Provide a certificate chain
and unencrypted private key readable by the Keycloak container user, with
restrictive host permissions. Keep them outside the repository. On SELinux hosts,
use an approved labeling/mount procedure; never disable SELinux. Remove temporary
bootstrap credentials only after a durable admin is established and tested (KCI-03).

```sh
docker compose -p sixpay-keycloak-pg-prod --env-file .env.kci-pg-prod -f docker-compose.common.yml -f docker-compose.postgres.yml -f docker-compose.production.yml config --quiet
docker compose -p sixpay-keycloak-pg-prod --env-file .env.kci-pg-prod -f docker-compose.common.yml -f docker-compose.postgres.yml -f docker-compose.production.yml up -d --wait --wait-timeout 420
```

This starts `start`, not `start-dev`; HTTPS is bound only to host loopback.
No realm import or test client is present; production realm and service account
are later lots. For qualification verify certificate trust and `master` discovery
using the configured hostname and port. Do not expose ports publicly; KCI-06
qualifies direct HTTPS, reverse proxy/Caddy locally and in production, hostname,
certificate lifecycle and restricted administration. PostgreSQL traffic must
remain on a reviewed private network; if it crosses an untrusted network, require
verified database TLS before use. No port 9000 is published in any configuration.
Health uses the management readiness endpoint inside Keycloak, not curl.

## Local verification and gates

From this directory run `python -m unittest discover -s tests -p 'test_*.py' -v`
(or `py` on Windows). Existing static tests still validate the historical fixture.
Run each Compose `config --quiet`, then qualify all three configurations on
separate disposable environments. Confirm readiness, successful initial token
issuance in local fixtures, wrong-secret refusal, persistence across recreation,
and PostgreSQL failure blocks startup. Inspect rendered configuration only in a
private terminal; never copy secrets. For local token checks use
the existing verifier with a securely prompted secret rather than reading the
historical `.env`. For example (Windows; use `python3` on Linux):

```powershell
py -c "import getpass,os,runpy,sys; os.environ['SIXPAY_M2M_TEST_CLIENT_SECRET']=getpass.getpass('Local test client secret: '); sys.argv=['verify_token.py','--base-url','http://localhost:8181','--negative']; runpy.run_path('verify_token.py',run_name='__main__')"
```

Use port 8182 and its corresponding secret for the PostgreSQL local fixture.
The verifier accepts only loopback origins and has no `--env-file` option.
For future backend integration use the exact discovery issuer and corresponding
JWK URL for the selected port; do not enable production M2M in this lot.
See IAM runbook
for subsequent privileged account setup. No direct creation of managed clients
outside SIXPAY, no migration of the historical realm, no contract change.


## KCI-03-HF03 — Absent bootstrap credentials

The persistent local and production overlays declare both bootstrap variables
as mapping keys without values. Compose resolves them from the selected
private environment or shell; unresolved keys may be omitted from the
container or represented as bare unset names by Docker inspect (observed with Compose v5.7.0). The current
shared runtime parser recognizes bare names as unset and rejects duplicates;
explicit empty values remain assignments and are forbidden.
Do not use empty-string defaults (`${VAR:-}`): Keycloak 26.8.1 rejected that
configuration after bootstrap retirement. For a fresh instance supply both
nonempty values; for an initialized instance after retirement remove both
keys entirely from the private dotenv file and shell, not merely their values.
Never supply just one value. Keep all other settings and storage unchanged.
`config --quiet` alone is not runtime proof. Before recreation, inspect only
presence of the two keys in the resolved service environment (never print
values or full configuration). After recreation verify with the shared parser that neither key has an
assignment in the actual container environment, readiness is healthy, the
permanent identity and technical client UUIDs persist, and the retired user
is absent. Qualify both initial bootstrap and post-retirement startup in
separate disposable environments; never reset existing storage for this test.

For the KCI-06 reverse-proxy overlay and permanent private human administration
configuration, see [config/kci06/README.md](config/kci06/README.md). The direct
TLS and historical local combinations above are unchanged.
