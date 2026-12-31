# SIXPAY CONNECT — KCI-06 handoff

Status: GO for preparation of production security hardening only; production NO-GO. KCI-05 functional closure with reservations. Qualification reference `65035e2b054d1eec83728205e52caed273764929`, observed branch `feat/repository-baseline-consolidation-cucumber`. Reconfirm authoritative revision from next task/environment, never derive it from this handoff. Context INCOMPLETE_CONTEXT: mandatory sources retrieved, exhaustive review not attested. No deployment, privilege/contract/flag change or external mutation authorized by this handoff.

## 1. Read before acting

Load AGENTS, ENGINEERING_CONTEXT, manifest alwaysLoad, master prompt last; then relevant active architecture, contracts and implementation. Read `KCI05_QUALIFICATION_REPORT.md`, `KCI-05-FOLLOWUP-01.md`, `KCI05_HANDOFF.md`, `KCI04G_QUALIFICATION_REPORT.md`, `KCI-04G-FOLLOWUP-01.md`, `KCI04A_IAM_MATRIX.md`, `IAM_BOOTSTRAP_KCI04.md`, `ADMINISTRATION_IAM_RUNBOOK.md`, `OAUTH_POLICY_KCI04.md`. Verify registry statuses and approval limits. Inspect Keycloak admin adapter/config, Security JWT filter, bootstrap wiring and profiles; do not redesign working lifecycle. HF01 only removes the native association after confirmed new creation; preserve all invariants. No historical source as active authority.

## 2. Starting state to preserve

Keycloak 26.8.1, HTTPS loopback 8543, realm sixpay-m2m, persistent PG, isolated project sixpay-keycloak-kci04g; preserve older labs, baseline backup and existing database. Runtime admin sixpay-m2m-admin, separate human sixpay-iam-admin. Audience sixpay-api, RS256, TTL 300s partner / 60s admin. External JVM V2 CA truststore works locally; Regional mTLS bundle separate. No secret in handoff. Strict entitlements true; recovery maintenance false; automated rotation deferred. Do not repeat KCI04 bootstrap Apply/Verify on expanded realm; initial-installation assumptions no longer hold.

| Client | End state |
|---|---|
| socadel-m2m-kci05 | Last observed disabled Keycloak, no Security link, D12 UNRESOLVED; preserve for FOLLOWUP-01 |
| socadel-m2m-kci05-hf01 | Keycloak disabled, Security enabled=false/emergency_revoked=true, D12 barrier true, revocation COMPLETED, policy v4 retained |
| guiness-m2m-kci05-hf01 | Active, distinct GUINESS partner, policy v1 CONFIRMED, optional initiate/read; manually rotated secret, use only authorized local follow-up |

Payment SOCADEL `PAY-69566DFF80C545BEAE678E6E75`, 110 XAF, last PENDING_CONFIRMATION, no OTP confirmation/settlement demonstrated. Do not resume payment for IAM qualification. 10 nominal D12 operations completed, five entitlement changes confirmed, 20 Security audits. Preserve evidence, do not clean historical records or reactivate revoked client.

## 3. Proposed KCI-06 work sequence (subject to approved sources)

| Step | Goal | Exit evidence |
|---|---|---|
| 06.A | Preflight and threat model, local vs target topology | Selected revision, actual config/flags, trust boundaries, active contracts, open risk register; no implicit security changes |
| 06.B | Production TLS/mTLS design and qualification | Trusted chain, SAN/hostname, remote issuer/JWK match, certificate renewal/revocation policy, mandatory gateway client auth as applicable, no verification bypass; prove Regional mTLS non-regression |
| 06.C | IAM least privilege and network isolation | Separate human/runtime identities, effective privilege matrix, administrative endpoint exposure controls, no partner ability to manage realm, no extra scopes; realm-wide manage-clients residual risk explicitly decided by owner |
| 06.D | JWT and entitlement security matrix | Real backend rejection tests for wrong issuer/audience/signature/expiry, withdrawn scopes, disabled/revoked identity, isolation and failure conditions; reuse prior evidence, close temporal/identity gaps without reactivating revoked identities |
| 06.E | Credentials and trust material controls | Storage external to Git, protected ACLs, no logs, integrity, certificate/secret renewal and emergency response; verify manual rotation audit; automated Vault remains deferred unless separately approved |
| 06.F | Security acceptance and handoff | Correlated evidence, applicable gates with actual exit codes, unresolved risks/decisions, explicit production approval still separate |

These subdivisions are proposed planning labels, not new approved requirements. Do not grant roles, change security contracts, enable recovery/rotation, change production trust or network configuration, or deploy without explicit authorization. If a necessary change exceeds existing approval, stop for human decision. Use only isolated test identities for mutations, preserve historical revoked clients.

## 4. Remaining program gates

KCI-07: operational automation and runbooks, credential ACL and renewal, backup/restore evidence, recovery procedures, observability, target RHEL checks as applicable. KCI-08: final isolated clean-room qualification, one-shot bootstrap, restoration, full acceptance and explicit go/no-go. Sequence is proposed; verify against approved roadmap. Carry all open KCI-04G and KCI-05 follow-ups; avoid repeating successful campaigns solely for convenience. Full acceptance requires applicable mandatory evidence even if functional closure was accepted. Never claim production GO from local success.

## 5. Validation and delivery discipline

Start with smallest relevant test, then required broader gates. Check current registry and actual implementation before commands; candidate tests include KeycloakM2mClientAdministrationHttpTest, KeycloakM2mEntitlementProjectionHttpTest, M2mJwtAuthenticationFilterTest, M2mJwtStrictEntitlementFilterTest and M2mStrictRuntimeConfigurationTest. Mocked decoder tests do not replace real runtime proof. Capture command exit codes, sanitized logs and correlation IDs; never raw tokens/secrets. Report BLOCKED_ENVIRONMENT separately from FAILED_REPOSITORY. No commit/push/branch/deployment without explicit permission. KCI-05 closure documents are local deliverables, not committed; run documentation/manifests/hygiene gates after integration. Production NO-GO.
