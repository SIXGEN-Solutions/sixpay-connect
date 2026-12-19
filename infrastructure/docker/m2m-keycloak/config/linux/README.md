# Linux IAM operations kit — KCI08-F04

This kit uses the same Keycloak CLI for LOCAL, STAGING and PRODUCTION. The
examples are deliberately incomplete: no site DNS, private IP, approval,
credential or immutable container identity is inferred. Nothing is deployed
or enabled by installing the repository patch.

## 1. Prepare the selected Linux host

Prerequisites: Python 3.10+, Docker Engine and Compose, systemd, the approved
Caddy version and the PostgreSQL 15 / Keycloak reference images from the
runbook. Use the existing installation, target and recovery procedures;
do not create or modify a business database for IAM.

The examples below use STAGING. Select exactly one profile and adapt paths,
project, DNS, IP, network and certificate values to the approved inventory.
Use an independently approved operator account. The template assumes
`sixpay-iam` with a local Docker context; Docker socket/group access is
root-equivalent. Approve that privilege explicitly, isolate the IAM host,
and protect the account, code and configuration accordingly. systemd
hardening does not sandbox Docker API privileges.

For a new account/directory layout only (do not overwrite existing data):

```bash
IAM_ENV=staging
KIT=/opt/sixpay-connect/infrastructure/docker/m2m-keycloak
CONF=/etc/sixpay-iam/$IAM_ENV
BACKUPS=/var/lib/sixpay-iam/$IAM_ENV/backups

# Only if the account does not already exist, after approval:
sudo useradd --system --user-group --create-home --home-dir /var/lib/sixpay-iam --shell /usr/sbin/nologin sixpay-iam
# Only on the approved dedicated Docker host:
sudo usermod -aG docker sixpay-iam

sudo install -d -o root -g sixpay-iam -m 0750 /etc/sixpay-iam "$CONF" "$CONF/pki"
sudo install -d -o sixpay-iam -g sixpay-iam -m 0700 "/var/lib/sixpay-iam/$IAM_ENV" "$BACKUPS"
# Confirm these three destination files do not exist before copying.
sudo install -o sixpay-iam -g sixpay-iam -m 0600 "$KIT/config/linux/ops.$IAM_ENV.example.json" "$CONF/ops.json"
sudo install -o sixpay-iam -g sixpay-iam -m 0600 "$KIT/config/linux/final.docker.env.example" "$CONF/final.env"
sudo install -o sixpay-iam -g sixpay-iam -m 0600 "$KIT/config/linux/backup.$IAM_ENV.example.json" "$CONF/backup-job.json"
```

The deployed code under /opt/sixpay-connect is an independently reviewed
checkout, readable but not writable by the service account. No secrets in
the checkout, shell history, process arguments or journal. Complete files
using a protected editor. Use absolute canonical paths outside Git.
Review parent directory ownership, ACLs, mounts, and access by other users.
Do not use recursive chmod or chown.

## 2. Select the database and IAM configuration

- `ops.<environment>.example.json`: select the exact Docker context,
  project, direct HTTPS origin, canonical issuer, and CA bundle.
  For STAGING/PRODUCTION fill the independently approved address allowlist
  and approval reference. Never use LOCAL to bypass target checks.
- `final.docker.env.example`: dedicated PostgreSQL container/network,
  with the project-specific hostname. Do not publish the database port.
- For a native PostgreSQL deployment, use `final.native.env.example`
  **instead**, and copy `native-db.example.json` to a protected 0600
  external file. Fill its approved DNS, address, port, CA and reference;
  ensure its values agree with the dotenv. Existing native overlay and
  TLS/DB readiness checks apply unchanged.
- For a fresh installation only, create a protected copy of final.env as
  initial.env, append the two fields from `bootstrap.env.example` and fill
  them privately. Do not append bootstrap fields to final.env. The initial
  file is not used for scheduled backups. Retire bootstrap using the existing
  initialization/finalization flow and sanitize runtime environment.
- Use the CLI dry-run, install, initialize, finalize and lifecycle procedures
  in ../../OPERATIONS_RUNBOOK.md; do not recreate a qualified IAM target.

## 3. Certificates, key access and Caddy

Keep CA signing keys offline; deploy only service keys, certificate chains
and public trust material. The CA bundle must include the approved trust
chain. Validate certificate names, expiration and issuer independently.
Recommended permissions (or stricter when readable):

| File/directory | Owner/group | Mode |
| --- | --- | --- |
| Operator dotenv, ops/native/job JSON | sixpay-iam:sixpay-iam | 0600 |
| Archive directory | sixpay-iam:sixpay-iam | 0700 |
| Archives, metadata and evidence | sixpay-iam:sixpay-iam | 0600 |
| Keycloak service key | approved host owner / mapped container group | 0640 |
| Caddy service key and private config directory | root:caddy | 0640 / 0750 |
| Public CA/chain | approved root/operator ownership | 0644 or stricter |

The qualified Keycloak image uses a non-root identity; verify actual mapped
UID/GID and readable bind mounts, including rootless/user namespace
differences. Do not use 0777, world-readable private keys, insecure TLS
options or a blanket recursive permissions change. The Caddy account must
have access to its own PKI directory independently of the IAM operator.

Use the read-only audit as the relevant account, for example:

```bash
sudo -u sixpay-iam -H python3 "$KIT/keycloak_linux_permissions.py" \
  --private-file "$CONF/ops.json" --private-file "$CONF/final.env" \
  --private-file "$CONF/backup-job.json" \
  --public-file "$CONF/pki/approved-ca-bundle.pem" --backup-dir "$BACKUPS"
```

For native DB add the native JSON and PostgreSQL CA paths. Use
`--service-key` for service-key checks as a suitable reader. Audit checks
explicit files, not all ACLs or actual container/Caddy access. The existing
installation TLS preflight validates the actual Keycloak identity.

`Caddyfile.iam.example` is a site fragment (not a replacement Caddy global
configuration); `caddy.env.example` lists its external settings. Use
distinct issuer/admin origins, explicit bind addresses and an approved
administration CIDR list; never set the admin allowlist to all addresses.
Direct upstream is HTTPS on loopback. Use the direct certificate DNS as SNI
and the approved upstream CA. Integrate with the site's existing Caddy
service and restricted admin endpoint per the runbook. Validate the complete
configuration using the actual service user, EnvironmentFile and Caddy
version, before approved reload. E.g. for a service using user/group caddy:

```bash
sudo systemd-run --wait --pipe --collect --property=User=caddy --property=Group=caddy \
  --property=EnvironmentFile=/etc/caddy/iam/caddy.env \
  /usr/bin/caddy validate --config /etc/caddy/iam/Caddyfile --adapter caddyfile
```

Verify discovery/JWKS/token path, denial of /admin on the issuer, allowed
private admin routes, and remote-source denial. Test from an independent
network where applicable. A JVM truststore copy must retain existing
certificates. A TLS success from one source does not prove remote isolation.

## 4. Authorize an operational backup job

Complete backup-job.json with the exact full Keycloak container ID, and
either the exact full PostgreSQL container ID or absolute native DB JSON
path (other field null). Record an independently approved schedule
reference; in STAGING/PRODUCTION it matches the ops target approval.
Use the external canonical backup directory configured in the unit.
The account must have its selected Docker context and existing CLI
prerequisites; pre-load approved images. Non-LOCAL CLI refuses missing
images; LOCAL retains existing CLI image-preparation behavior.

```bash
sudo -u sixpay-iam -H python3 "$KIT/keycloak_backup_job.py" \
  --job "$CONF/backup-job.json" --dry-run
```

This is offline: no Docker/network or writes. Review target, identifiers,
backup destination, capacity, change window, code/config versions and
schedule. Only after independent approval, enter the printed PLAN_SHA256
in reviewed_plan_sha256 using a protected editor. The digest is private
evidence (it incorporates protected input hashes); do not publish it.
The digest is a drift guard, not a cryptographic signature or substitute
for external approval. Changes to protected inputs, container IDs, approved
CA or operational code invalidate the digest; review again. Do not rotate
or edit inputs concurrently with a running job.

After approval, run one controlled backup, either directly or via the
service, and inspect the result and evidence:

```bash
sudo -u sixpay-iam -H python3 "$KIT/keycloak_backup_job.py" \
  --job "$CONF/backup-job.json" --run
```

The adapter checks the recorded plan, takes a non-blocking directory lock
and invokes the existing CLI's dry-run then operational backup. It retains
all CLI runtime, exact-ID, DB and archive checks. Successful output means
a verified local archive, not a restore or production admission. The lock
only coordinates jobs using the same backup directory; it does not lock
independent manual operations or other hosts.

## 5. systemd activation (optional, separately approved)

The supplied unit uses the exact directory layout above. Review the
account, Docker socket access, filesystem protection, execution timeout,
schedule and deployment paths before installing. No timer is installed by
the patch. On a new installation, after verifying no existing units would
be overwritten:

```bash
sudo install -m 0644 -o root -g root "$KIT/config/linux/systemd/sixpay-iam-backup@.service" /etc/systemd/system/
sudo install -m 0644 -o root -g root "$KIT/config/linux/systemd/sixpay-iam-backup@.timer" /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemd-analyze verify "sixpay-iam-backup@$IAM_ENV.service" "sixpay-iam-backup@$IAM_ENV.timer"
# If not yet qualified through systemd, make one controlled service execution:
sudo systemctl start "sixpay-iam-backup@$IAM_ENV.service"
sudo systemctl show "sixpay-iam-backup@$IAM_ENV.service" -p Result -p ExecMainStatus
sudo journalctl -u "sixpay-iam-backup@$IAM_ENV.service" -n 50 --no-pager
# Only after separate approval and successful one-off service qualification:
sudo systemctl enable --now "sixpay-iam-backup@$IAM_ENV.timer"
systemctl list-timers --all "sixpay-iam-backup@$IAM_ENV.timer"
```

Template default: daily 02:00 UTC plus up to 5 minutes randomized delay;
Persistent=true can trigger a missed execution after downtime. Choose the
site-approved schedule before activation. Monitor job failures, missed
backups and disk use. There is no automatic retry. A nonzero status or
partial file requires investigation, not blind replay.

Before maintenance, stop the timer, ensure the service is no longer running,
and coordinate all manual operations in an exclusive window:
`sudo systemctl stop "sixpay-iam-backup@$IAM_ENV.timer"`.
Never delete a lock while in use. Revalidate and reapprove changed job
inputs after maintenance, then restart the timer only with authorization.

## 6. Recovery evidence and retention

Use the existing restore/rollback CLI on a separate approved isolated
database, keeping restored Keycloak offline until functional recovery and
revocation reconciliation are approved. Compare archive evidence and
independently recorded SHA256. Do not confuse SQL import with service
recovery. The kit does not automate restore, upgrade, reset, archive
deletion, encryption, offsite replication or external alert delivery.

Define retention and storage capacity before activating the timer; monitor
archive age, size, integrity and failures. Preserve the most recent verified
recoverable archives, relevant pre-upgrade snapshots and evidence; delete
only under an approved retention procedure after verified encrypted offsite
copy and recovery testing. RPO/RTO, offsite copy, encryption, external
monitoring and production admission remain separate operational gates.

## 7. Qualification

From the Keycloak directory run:
```bash
python3 -m unittest discover -s tests -p 'test_kci08_linux_kit.py' -v
python3 -m unittest discover -s tests -v
```

Run repository hygiene and Git diff checks from the repository root. The
Linux-specific actual lock test is skipped on non-Linux hosts. Unit tests
do not certify deployment, Docker socket authorization, real Caddy
configuration, native DB network access, systemd runtime, offsite backup or
production admission.
