# KCI-04B — Realm foundation (isolated laboratory only)

Reference: KCI04A_IAM_MATRIX.md, decisions D01, D02 and D08; source revision
`ee0d47d7b4a95eb91d8cb9f17f9fa3558de7dbdb`. No production authorization.
The policy is deliberately partial: realm name, enabled, no public registration,
and sslRequired=all (restrictive HTTPS laboratory candidate). This does not
approve a production TLS topology. Keycloak creates built-in clients and roles;
no SIXPAY client, user, mapper, scope, secret or TTL is installed by this step.
Provider defaults are not approved production policy. KCI-04C–G remain required.

Use only the isolated PostgreSQL HTTPS lab, localhost:8543, with a verified
backup and exclusive operator window. Do not weaken master authentication or
TLS to run this tool. The existing KCI-03 transport and version check are reused.
From infrastructure/docker/m2m-keycloak, in interactive PowerShell:

```powershell
py scripts/bootstrap_realm.py --base-url https://localhost:8543 --ca-file "$PkiRoot\keycloak-lab-ca.crt" --operator sixpay-iam-admin --dry-run
py scripts/bootstrap_realm.py --base-url https://localhost:8543 --ca-file "$PkiRoot\keycloak-lab-ca.crt" --operator sixpay-iam-admin --apply
py scripts/bootstrap_realm.py --base-url https://localhost:8543 --ca-file "$PkiRoot\keycloak-lab-ca.crt" --operator sixpay-iam-admin --verify
```

Repeat apply: existing compliant realm is unchanged; compare printed UUIDs.
Verify checks only policy fields, identity and absence of the named local fixture;
it is not a complete realm audit. Independent operator inspection must confirm
only built-in clients after initial creation. Existing clients are never modified.
If a write fails or readback is uncertain, stop and inspect; no automatic retry,
realm deletion, repair or volume reset. Recreate only the selected Compose
Keycloak project after backup, without deleting storage; verify UUID again.
Wrong CA/hostname, remote target, unexpected realm inventory, disabled realm,
policy drift and fixture presence must fail closed. Never create drift in a live
realm for testing. Offline unit tests cover representative negative paths;
TLS and provider behavior require actual local qualification.
