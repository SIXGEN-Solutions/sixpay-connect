# KCI-04F — Integrated IAM bootstrap

Reference: `331df51586b203c03d7717b14e5eb22f538f16ed` (traceability, not a permanent branch).
Requires KCI-03 permanent operator and KCI-02 persistent Keycloak 26.8.1.
Uses existing KCI-04B/C/D/E reconcile functions and one FreshAPI session.
No new provider permission, Java change, contract or dependency. No production GO.

| Control | Approved policy | Evidence / remaining gate |
| --- | --- | --- |
| Realm identity | sixpay-m2m, explicit master and existing realm UUID | B lab; F/G integrated |
| TLS and public registration | sslRequired=all; registration disabled | B lab; remote TLS KCI-06 |
| Payment catalog | Five unassigned scopes; no shared business audience | C lab; partner projection KCI-05 |
| Admin identity | sixpay-m2m-admin; client credentials; no interactive flows | D lab |
| Admin privileges | manage-clients, query-clients, view-clients | D local; effective production approval outstanding |
| TTL | 300 s realm, 60 s admin override | E lab; partner token KCI-05 |
| Refresh and signature | No M2M refresh, RS256 | E lab; partner proof and cryptographic integration outstanding |
| Clock skew | 30 s M2M Spring decoder | E targeted tests; not verified by this script |
| Secrets | Restricted storage outside Git; no implicit rotation | D06; KCI-07 OS permissions and continuity |
| Backend full verification | Required | KCI-04E owner reported exit 1; root cause not established |
| RHEL, remote origin | Portable Python, current loopback guard preserved | KCI-06/07/08; not yet qualified |

## Existing laboratory

Run from `infrastructure/docker/m2m-keycloak`. Python 3.9+; Linux/RHEL
`python3` (or versioned interpreter), Windows `py`. Supply independently
confirmed UUIDs and CA. Current B/C policy still restricts origin to
`https://localhost:8543`, realm and operator to approved lab identities.
Do not bypass these guards. Remote production topology needs separate approval.

```bash
python3 scripts/bootstrap_iam.py --base-url "$KC_ORIGIN" --ca-file "$KC_CA" --operator "$KC_OPERATOR" --realm "$KC_REALM" --master-id "$KC_MASTER_ID" --realm-id "$KC_REALM_ID" --client-id "$KC_ADMIN_CLIENT" --dry-run
```

Repeat with `--verify`, then `--apply` only after backup and exclusive IAM
window, then `--apply` again. Existing compliant environment: zero confirmed
administrative writes. Dry-run is PLAN_ONLY, not proof of live conformity.
Verify/apply must report VERIFIED. Compare printed realm, five scope, admin
client and service account UUIDs before/after restart. Secret continuity across
runs must be established independently without logging the secret.

## Fresh isolated laboratory (KCI-04G qualification)

With only master and a permanent administrator, replace `--realm-id "$KC_REALM_ID"`
with `--expect-absent`. Dry-run checks absence and prints deferred stages; it
cannot verify resources not yet created. After backup and explicit confirmation,
apply creates the realm, records its UUID and proceeds in B/C/D/E order. Record
that UUID immediately. Subsequent runs must supply `--realm-id` with the recorded
UUID; `--expect-absent` refuses an existing realm. No blind resumption after an
uncertain response. Inspect partial state manually; no automatic rollback or
reactivation. Existing admin with incomplete scope catalog is refused before
scope mutations. Partner clients are outside this initial installation path.

## Evidence and boundaries

The summary counts confirmed successful administrative HTTP writes, not logical
objects or token acquisitions. A failed response can leave state uncertain;
stop even if confirmed count is zero. Existing E verification includes D and
B/C inventories, so the orchestrator avoids one redundant D call for existing
clients. No claims of cryptographic partner token validation, full backend
qualification, performance improvement, production readiness or RHEL execution.
No credentials in arguments, logs or generated report. Record non-secret IDs
and exit codes externally. Use synchronized clocks. Keep the existing scripts
for targeted diagnostics and regressions.

```bash
python3 -m unittest discover -s tests -p 'test_bootstrap_iam.py' -v
python3 -m unittest discover -s tests -p 'test_*.py' -v
```


## KCI-04F-HF01 — read-only verification performance

The integrated `--verify` path reuses its initial validated inventory in D,
retains D's intermediate and final inventories, and checks E policy before and
after D. It performs three complete inventories rather than eleven on a
successful existing-realm verification. D's full hardening, role inheritance,
negative token checks, secret continuity and final inventory checks remain.
E still verifies the real administrative token's lifetime and claims. JWT
header inspection is not independent cryptographic signature proof.

No persistent cache or automatic retry. `--apply` and `--dry-run` preserve the
existing stage behavior; write paths retain their fresh checks. The initial
lab-only restrictions, no-production authorization and partner runtime proof
pending KCI-05 are unchanged.

The final summary reports actual HTTP call attempts, operator token requests,
aggregate HTTP call duration and total elapsed time excluding user input.
A successful integrated verify reports three complete inventories from the
fixed verified path. Compare elapsed time with the previous local measurement;
performance targets are not guarantees. Test both standalone and integrated
verification, reject policy drift, and repeat after PostgreSQL recreation.
