# KCI-03 — Local administrative bootstrap

Candidate for local qualification only, Keycloak 26.8.1. Read together with
ADMINISTRATION_IAM_RUNBOOK.md and INSTALLATION.md. Existing backend contracts,
realm fixtures, credentials and managed partner clients remain untouched.
Do not use on public production, historical incident environments or shared
realms. Use a confirmed isolated loopback instance and an exclusive IAM operator
window; back up the database/volume first. No automatic execution at server startup.

From infrastructure/docker/m2m-keycloak, use Python 3.9+ in an interactive terminal.
Example for the persistent H2 lab (use 8182 for the local PostgreSQL lab):

```powershell
py scripts/bootstrap_keycloak.py --base-url http://localhost:8181 --operator admin --iam-user sixpay-iam-admin --technical --dry-run
py scripts/bootstrap_keycloak.py --base-url http://localhost:8181 --operator admin --iam-user sixpay-iam-admin --technical --apply
py scripts/bootstrap_keycloak.py --base-url http://localhost:8181 --operator sixpay-iam-admin --iam-user sixpay-iam-admin --technical --verify
```

The username is an example, not a required global identity. The local operator
uses existing master admin-cli password grant; do not enable it if disabled or
weaken MFA to use this tool. No secrets on command line or printed. New human
account needs profile fields and distinct password (at least 16 characters).
The master admin role is privileged; never supply human credentials to SIXPAY.
Dry-run reports presence/absence, not a full effective permission audit. Existing
technical clients are verified without repair or rotation. New client is created
 disabled, local role and scope mappings set, read back, then enabled and verified
using existing verify_admin_hardening.py. No realm creation or realm-wide changes.
A failed/uncertain mutation stops; partial objects can remain. Review independently
before resuming; no blind retries, automatic rollback, deletion or repair. Never
reset a database/volume to resolve a conflict.

For HTTPS production-mode lab, omit --technical (business realm is KCI-04):

```powershell
py scripts/bootstrap_keycloak.py --base-url https://localhost:8543 --ca-file "$PkiRoot\keycloak-lab-ca.crt" --operator admin --iam-user sixpay-iam-admin --apply
py scripts/bootstrap_keycloak.py --base-url https://localhost:8543 --ca-file "$PkiRoot\keycloak-lab-ca.crt" --operator sixpay-iam-admin --iam-user sixpay-iam-admin --verify
```

TLS chain/hostname validation uses Python SSL defaults and optional CA file.
This does not implement production CRL/OCSP policy. No TLS bypass.

Retirement is a separate explicit apply as the permanent operator, with the
expected temporary user UUID and confirmation. Verify independent login (including
console if applicable), preserve recovery capability and backups, and complete
technical verification first where applicable. Example for HTTPS lab (use actual UUID):

```powershell
py scripts/bootstrap_keycloak.py --base-url https://localhost:8543 --ca-file "$PkiRoot\keycloak-lab-ca.crt" --operator sixpay-iam-admin --iam-user sixpay-iam-admin --apply --retire-bootstrap admin --bootstrap-id EXPECTED_UUID
```

Refuses deletion if temporary marker or UUID differs. Re-run verify after retirement.
After retirement succeeds and permanent access is independently reverified,
remove both bootstrap variables from the selected private `.env.kci-*` file
and clear any exported shell overrides. KCI-03-HF02 makes both values optional
in the persistent local overlay, matching the production-mode overlay. For a
fresh database/volume, both values must still be supplied for initial bootstrap;
never start a fresh instance with only one or neither. Keep the test-client and
PostgreSQL credentials unchanged. Run Compose `config --quiet` before recreating
only the selected persistent qualification project, without deleting storage.
Verify permanent authentication, unchanged permanent and technical UUIDs,
absence of the retired user, and technical token acquisition where applicable.
Do not reintroduce the temporary account. Retain recovery procedures and backups.
The historical Compose remains unchanged.

The technical secret is verified in memory, never exported. Adopt it via the
existing authorized secret delivery procedure in ADMINISTRATION_IAM_RUNBOOK.md;
no backend config changes or Vault dependency. The existing verifier is limited
in scope; no proof of inter-realm isolation or managed-marker enforcement is implied.
Production privileges and credential lifecycle remain separate admission gates.

Tests: `py -m unittest discover -s tests -p "test_*.py" -v`. Unit tests cover
loopback restrictions, read-only mutation guard, ambiguous identity lookup and
human verification. LIVE qualification must cover all mutation and failure paths,
including independent authentication, no duplicate identities or rotated secret,
existing incompatible objects refused, no bootstrap retirement on failure,
wrong hostname/CA refusal, and persistence after recreation. Never run LIVE tests
on historical clients. No execution evidence is claimed by this document.


## KCI-03-HF03 — Absent bootstrap credentials

The persistent local and production overlays declare both bootstrap variables
as mapping keys without values. Compose resolves them from the selected
private environment or shell; unresolved keys are omitted from the container.
Do not use empty-string defaults (`${VAR:-}`): Keycloak 26.8.1 rejected that
configuration after bootstrap retirement. For a fresh instance supply both
nonempty values; for an initialized instance after retirement remove both
keys entirely from the private dotenv file and shell, not merely their values.
Never supply just one value. Keep all other settings and storage unchanged.
`config --quiet` alone is not runtime proof. Before recreation, inspect only
presence of the two keys in the resolved service environment (never print
values or full configuration). After recreation verify that neither key is
present in the actual container environment, readiness is healthy, the
permanent identity and technical client UUIDs persist, and the retired user
is absent. Qualify both initial bootstrap and post-retirement startup in
separate disposable environments; never reset existing storage for this test.
