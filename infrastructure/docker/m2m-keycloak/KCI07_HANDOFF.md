# SIXPAY CONNECT — KCI-07 handoff

GO for preparation of operational automation; production NO-GO. Date 2026-12-17. Observed GitHub HEAD `84ebe5b707746c4b24e5737cc15b9aaf1407edb6`, branch `feat/repository-baseline-consolidation-cucumber`; administrative ingress V2 qualified locally but not in observed remote HEAD. This is an observation, not the next authoritative revision. Reconfirm selected branch/SHA and integrate V2 plus closure docs before implementation. Context INCOMPLETE_CONTEXT: exhaustive review not attested. No commit/push/deploy authorized by this handoff.

## 1. Read and preserve

Load AGENTS, ENGINEERING_CONTEXT, manifest alwaysLoad, master prompt last. Then `KCI06_QUALIFICATION_REPORT.md`, `KCI06_OPERATING_POLICY.md`, `KCI06_HANDOFF.md`, `KCI05_QUALIFICATION_REPORT.md`, `KCI-05-FOLLOWUP-01.md`, `KCI-04G-FOLLOWUP-01.md`, `INSTALLATION.md`, `BOOTSTRAP_KCI03.md`, `IAM_BOOTSTRAP_KCI04.md`, `ADMINISTRATION_IAM_RUNBOOK.md`, `config/kci06/README.md`, existing Compose and scripts/tests. Use registry and relevant current contracts; do not treat historical documents as active requirements. Verify local worktree and baseline ancestry. Reuse common/postgres/production/KCI06 overlays, `scripts/prepare-keycloak-db.sql`, existing `bootstrap_keycloak.py`, `bootstrap_iam.py`, `iam_target.py` and read-only verifiers; inspect exact flags and semantics before composing commands. No duplicate IAM logic or new orchestrator. Preserve previous environments, current KCI06 main volume, restore volume and backups. Current realm is expanded: initial B/C/D/E exact-catalog installation Verify/Apply must not be used as generic operational reconciliation.

## 2. Approved scope: ten operations

| Operation | Reuse / gap to inspect | Acceptance |
|---|---|---|
| Installation | Existing Compose, SQL prep, native Caddy instructions | Explicit environment, DNS/network/cert/secret preflight, correct DB ownership, no accidental overwrite; service ready |
| Initialization | Existing human bootstrap and integrated IAM scripts | Fresh target only, exact UUID/approval guards, permanent admin and retirement, one-shot evidence, no blind retries |
| Start | Compose with explicit project/files/env | Healthy/readiness within bounded timeout, nonzero on failure |
| Verify | Existing policy verifiers; inspect expanded-realm behavior | Read-only operational verification without mutation, distinguish initial inventory from live managed clients |
| Restart | Existing Compose lifecycle | Correct target only, preserve DB/UUID/credential, readiness and no bootstrap reappearance |
| Stop | Existing Compose lifecycle | Graceful bounded stop, no volume deletion or unrelated service stop |
| Backup | Manual qualified dump/list/copy/hash procedure | Daily protected archive, manifest, offsite encryption, retention 30d, failure signaling per approved policy |
| Restore | Manual isolated PG and Keycloak recovery | Checksum and compatible versions, role/ACL recreation, transactional restore, functional verification, no active overwrite |
| Update | Version pin and approved policy | Explicit target/version, dry-run plan, prebackup, staging proof and compatible rollback plan; no auto update |
| Reset LOCAL | Inspect existing disposable fixtures | Hard local-only gate, explicit disposable identity/project/volume, reject shared/protected/remote targets, confirmation; never reset KCI06 or older labs |

This is one bounded automation lot; no new independent IAM or PKI project. Inventory existing operations first and implement only missing/incomplete pieces. Proposed implementation choice (not approved dependency): small cross-platform Python orchestration around existing commands and native Linux/PowerShell runbook where platform-specific actions are required; decide after actual inventory. Preserve previous script interfaces. Commands must return reliable exit codes, validate inputs, use explicit target identity and bounded timeouts, avoid secret arguments/logs, and not silently retry ambiguous mutations. Idempotence where expected; destructive operations fail closed. Explicit staging/production approval refs and allowed private addresses remain required, no credentials or targets in source.

## 3. Suggested execution order

1. Reconcile current local V2 with GitHub; integrate closure docs and run gates. Inventory existing commands/tests and identify actual gaps for the ten operations; no changes yet until selected revision known.
2. Build only missing operational wrappers/runbook: install/init/start/verify/restart/stop using existing mechanisms; targeted tests for target guards, exit status, idempotence and secret redaction.
3. Implement backup/restore automation per approved operating policy. Use disposable isolated environments; preserve current recovery evidence; demonstrate failure modes and credential continuity. Offsite destination/encryption and retention implementation details require operator input.
4. Implement controlled update plan/qualification and LOCAL reset guard. No real production upgrade/reset. Validate targeted tests then relevant repository gates. Record report KCI-07 and handoff KCI-08.

## 4. Open evidence carried forward

Read the complete prior follow-up registers; do not close them implicitly. KCI06 contributions: fresh Apply success and isolated restore functional success; historical secret continuity still needs independent evidence, older backup restore not claimed, target RHEL measurements outstanding. KCI05 incident 01.1 and old-token evidence 01.2–.4, rotation audit 01.5 remain open; 01.6/.8 ACL and trust inventory partial; 01.7 correlated Regional HTTPS/mTLS call still missing; 01.9 negative real JWT/failure matrix open; 01.10 source/gate review incomplete. Reuse existing evidence before authorizing any repeat. No historical reactivation, direct SQL repair, credential rotation solely for testing or blind retry. Target admin source isolation (including NAT and master login), management reachability, bank PKI revocation, cross-DB and TLS, Payment ingress mTLS/frontend proxy bypass, least-privilege risk acceptance and monitoring remain admission issues. Backup encryption/offsite/retention and upgrade runtime not yet demonstrated. RTO end-to-end not measured. Assign owners with project owner, not guessed here.

## 5. KCI-08 boundary

Clean-room isolated environment, no dependence on earlier lab state; use delivered installation/initialization and operational procedures, representative M2M provisioning/auth/payment with Regional correlation, restart, backup and restore, security negative controls and final gates. Measure RPO/RTO, qualify target Linux and actual remote restrictions, consolidate remaining mandatory evidence and obtain human GO/NO-GO. Do not replay every prior test merely for convenience. Preserve all existing data and environments. No production admission inferred from KCI06 or KCI07.

## 6. Deliverables and validation

KCI07 exit: all ten operations documented and qualified with actual exit codes, safe operator runbook, no hidden state, closure report and KCI08 handoff. Run targeted tests, applicable Python suite, manifest/master/contract/classification/documentation/hygiene gates, git diff --check and git status --short. Distinguish BLOCKED_ENVIRONMENT from FAILED_REPOSITORY. No commit/push/PR/merge/deploy without explicit permission. Full repo worktree and dynamic validation not performed by this handoff author.
