# KCI08 — Operational handover

## Status and authority

KCI08 concludes the Keycloak/Caddy/PKI engineering work within the reported
LOCAL and offline qualification scope. See the
[qualification synthesis](KCI08_QUALIFICATION_REPORT.md) for the evidence,
limitations and conditions that remain open.

Reference for this handover: `9f84ce77bb45205213cfb024ecb18dd83d396559`.
Use the revision supplied by the next task, not this historical reference,
to analyze or change implementation. No production deployment, upgrade,
timer activation, restore activation or external mutation is authorized by
this handover.

## Operational source map

| Need | Current entry point |
| --- | --- |
| Select target and supported operation | [Operations runbook](OPERATIONS_RUNBOOK.md) |
| Linux deployment inputs, PKI, permissions, scheduled backup | [Linux kit](config/linux/README.md) |
| Foundational PostgreSQL / persistent Compose preparation | [Installation](INSTALLATION.md) |
| Administration and controlled IAM operations | [Administration IAM runbook](ADMINISTRATION_IAM_RUNBOOK.md) |
| Reverse proxy and restricted administration baseline | [KCI06 configuration](config/kci06/README.md) |
| Cross-layer regression | [F05 tests](tests/test_kci08_qualification.py) |

The legacy local demo is documented separately in [README](README.md).
It is not the production installation. The manual installation and
industrialization Word guides are supporting operator references; use
the current versioned runbooks for F01–F05 flags and security guards.
Never preserve local secrets or environment-specific values in Git.

## Entry checklist for the real Linux environment

1. Select STAGING first; identify the approved target and choose Docker
   PostgreSQL or native PostgreSQL, never both.
2. Provision the approved private DNS/addresses, distinct direct and
   canonical origins, Caddy public/private listeners, service identities,
   CA/service certificates, protected files and IAM database. Use the
   Linux templates as examples, not deployment-ready configurations.
3. Use the exact external ops JSON, final/initial dotenv as applicable,
   container IDs and approval references. Review operation-specific
   dry-run output; then execute only in the approved exclusive window.
4. For fresh IAM: install, record master/bootstrap IDs, initialize and
   retire bootstrap. Use controlled recovery on an uncertain outcome;
   never reinitialize an already created realm. Finalize and preserve
   current IAM IDs and credential continuity.
5. Verify the actual host, TLS and Caddy/admin restrictions from approved
   independent sources, IAM/database isolation, backend truststore
   integration and partner authorization. Verify existing integrations
   remain unaffected.
6. Perform a controlled backup and independently approved isolated
   functional recovery with revocation reconciliation. Validate offsite
   encryption, retention, monitoring, RPO/RTO and a reviewed scheduled
   backup plan before activating the timer.
7. Record STAGING acceptance. Only then obtain independent PRODUCTION
   authorization and repeat the essential site-specific admission gates
   using production inventory, never the laboratory values.

## Stop conditions

- Invalid or changed target/identity, approval, input, TLS, readiness,
  archive or network boundary: stop and investigate.
- Exit 4 or uncertain mutation: inspect selected target and evidence;
  do not automatically retry, reset or roll back.
- Do not run duplicate active signing identities or restore over a live
  source database. Actual upgrade remains blocked pending
  version-specific admission; reset is disposable LOCAL only.
- External approval references and reviewed-plan digests are attestations,
  not a replacement for human authorization.

## Recommended next work

Return to SIXPAY delivery work after documentary gates and commit approval.
When the actual deployment is scheduled, open a separate site-specific
STAGING admission change. Production GO remains a separate authorization,
not an additional LOCAL workshop. Do not reopen KCI08 solely to repeat
already reported laboratory gates.

Keep operational evidence and the generated delivery script outside Git.
