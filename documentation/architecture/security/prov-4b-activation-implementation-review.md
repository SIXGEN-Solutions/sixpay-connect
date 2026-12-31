# PROV-4B — Local activation implementation / mandatory release gates

**Local implementation approved by project owner; production release NOT approved.**

1. New administrative POST operation is role-restricted. No Payment scopes or secrets are issued.
2. Administration persists one operation per machine and correlation; remote Keycloak mutation is not part of the local PostgreSQL transaction.
3. Keycloak-first ordering relies on Security's `enabled=true`-only resolution on **every** Payment route.
4. A timeout or uncertain provider PUT is represented as UNKNOWN. Reconciliation reads Keycloak; no blind repeat.
5. A STARTED operation found after crash is never blindly retried. Remote state must be reread and handled conservatively.
6. Production release requires verifying all Payment routes with already-issued JWTs after link disable, including concurrent requests and gateway/mTLS enforcement.
7. **Important**: after success confirmation the user must prove effective scopes, token audience and authorization. A Keycloak `enabled` flag alone is not sufficient.
8. **Important**: crash/concurrency handling and all state transitions require real PostgreSQL/Keycloak integration tests before release. No local gates were run by the script author.
9. Hardening follow-up: per-client serialization of in-flight activation and a controllable/operator reconciliation workflow must be verified; audit and recovery tests must cover interrupted states.
10. IAM must approve realm isolation, `manage-clients` privilege exposure, existing credentials and external vault policy.

No commit, push, PR or deployment is performed by the local script.
