# SIXPAY CONNECT — KCI-05-FOLLOWUP-01

Status: OPEN. Qualification reference `65035e2b054d1eec83728205e52caed273764929`, branch observed `feat/repository-baseline-consolidation-cucumber`. This is a local qualification evidence register, not new authorization or an active contract. See `KCI05_QUALIFICATION_REPORT.md`, `KCI06_HANDOFF.md` and existing `KCI-04G-FOLLOWUP-01.md`.

## 1. Initial provisioning incident

Client `socadel-m2m-kci05`, owner `SOCADEL-PAY-2026`; D12 PROVISIONING UNRESOLVED, version 2, correlation `4eb6a211-b2c3-4d64-992d-2524a5678a83`. Created 2026-12-14 02:36:00.428233 UTC; updated 02:36:02.019117 UTC. D12 revocation_reserved=false. No Security identity row and no matching Security audit row in targeted Q01/Q08. Last observed Keycloak client disabled, native `service_account` default association present, initial HTTP 409. HF01 fixes new creation only; does not repair this client. The later successful HF01 client is a distinct identity and is now durably revoked.

Required next steps: verify current exact client UUID, ownership, disabled state and D12 history with read-only approved surfaces; consult active registry/contract and implemented D12 operator recovery procedure on selected revision; determine whether existing procedure supports this specific no-link incident. If unsupported, record gap and seek approved decision before new behavior. No direct SQL mutation, no blind retry, no manual scope repair/deletion, no reactivation or forced COMPLETED. Preserve all evidence. Close only with approved reconciliation/disposition, matching provider and Security states, durable operation outcome and audit evidence. An explicit approved disposition may retain historical unresolved evidence; do not silently relabel it.

## 2. Open evidence register

| ID | Remaining work | Acceptance evidence / proposed destination |
|---|---|---|
| 01.1 | Initial D12 incident reconciliation | Approved procedure and correlated proof as above; schedule before production acceptance |
| 01.2 | Withdrawn entitlement with pre-withdrawal JWT | Same token fingerprint or jti, exp, request timestamps, before 200 / after 403 while unexpired; recover existing evidence first; isolated authorized repeat only if needed |
| 01.3 | Revoked identity with pre-revocation JWT | Same proof, before 200 / after refusal while unexpired; SQL barriers already confirmed. Never reactivate SOCADEL; if repeat required use explicitly authorized disposable identity |
| 01.4 | Cross-partner isolation | Recover exact GUINESS JWT claims used for 404 (azp, scope, expiry, correlation); SQL distinct owners already proven. Later rotation token claims do not prove earlier GET token |
| 01.5 | Manual rotation audit | IAM admin event and before/after Security policy/identity proof; old secret rejection and new secret acceptance already observed. No unnecessary repeat; document manual process outside D12 |
| 01.6 | Credential protection | Verify out-of-Git storage, least privilege ACLs, no logs/exports, old secret disposal, runtime injection; KCI-06/07 |
| 01.7 | Regional regression | Demonstrate actual HTTPS/mTLS call with existing dedicated SSL bundle and V2 JVM truststore, no trust bypass. Investigate timeout only if reproducible; no unverified timeout change |
| 01.8 | Truststore integrity | Inventory CA entries/no private keys, SHA256 integrity, ACL/read-only deployment, public roots preserved, renewal procedure; passwordless local truststore not production-approved |
| 01.9 | Real negative JWT and failure paths | Wrong issuer/audience/signature, expired JWT, non-confirmed policy/provider or Security failures as applicable; use current approved tests and isolated lab; no production data |
| 01.10 | Governance/gates | Full source review and local documentation gates after adding closure files; retain HF01 Maven/doc output or CI evidence; do not claim rerun |

KCI-04G follow-ups remain independently open unless evidence accepted: secret continuity, isolated restore, clean one-shot bootstrap, RHEL performance, initial 401 investigation if reproducible, missing printed evidence, historical H2/revoked-client evidence and production security/operational gates. KCI-05 local revoked-client proof contributes but does not establish all earlier requirements. Vault automatic rotation remains deferred; no claim it was tested. Owners and deadlines to be assigned by project owner. Production NO-GO until applicable mandatory gates closed and explicitly approved.
