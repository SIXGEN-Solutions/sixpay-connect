# SIXPAY CONNECT — KCI-06 operating policy

Status: policy principles approved by project owner in conversation on 2026-12-17; target admission and implementation qualification remain separate. Applies to LOCAL, STAGING and PRODUCTION with distinct configuration, data, secrets and authorization. No actual production deployment authorized. Reference qualification: `KCI06_QUALIFICATION_REPORT.md`.

## 1. Security and infrastructure

| Area | Approved policy |
|---|---|
| Human administration | Dedicated private ingress, TLS certificate matching admin origin, approved source CIDRs, restricted operator access |
| Technical administration | Dedicated private backend-to-Keycloak network; independent runtime service account; no human credential reuse |
| Public access | OIDC discovery, JWKS, token only; master login/resources only for approved admin sources, never public admin REST/console |
| Secrets | Restricted directories outside Git, runtime injection, manual rotation/revocation; no raw secrets, tokens or data in logs; Vault automation deferred per D06 |
| PostgreSQL | Native private production server, dedicated IAM database and nonprivileged role; no public port |
| Management | 9000 not publicly exposed, health/metrics limited to authorized monitoring |
| TLS | Approved bank PKI and hostname/chain validation; no verification bypass; separate Regional mTLS bundle retained |
| Linux | SELinux enforcing, approved firewall and file permissions |

Keycloak admin roles remain exact previously approved realm-management manage-clients/query-clients/view-clients; no realm-admin grant or Payment scope expansion. Residual realm-wide manage-clients risk requires owner acceptance before production. Runtime admin TTL 60 s, partner TTL 300 s, RS256, partner audience sixpay-api, strict entitlements enabled in qualified LOCAL only. No production flag change implied. Preserve issuer independently of administrative origin. NAT gateway trust is not sufficient evidence of administrative source isolation. Verify actual network origin and fail closed. Production DNS/CIDRs, PKI revocation/renewal, database TLS and cross-database privileges, frontend forwarding and Payment ingress mTLS require separate decisions/evidence before admission.

## 2. Backup and restoration

Approved: daily PostgreSQL logical backup `pg_dump -Fc`, mandatory pre-upgrade backup, 30-day retention, encrypted off-server copy, SHA256 and archive catalog checks, RPO target <=24 h, RTO measured in KCI-08, periodic restore and after major evolution. Exact schedule, encryption/key management, destination and restore-test cadence to be selected by operations; no claim these are implemented.

KCI-07 operational requirements derived from the policy: authenticate with approved credential delivery; restrict directory/archive access; fail if dump, checksum, archive validation or offsite copy fails; never log credentials. Record UTC timestamp, selected environment, image/database version, archive size/checksum, status and duration in sanitized manifest. Archive roles are not included by pg_dump: recover role/database ownership/ACL and configuration separately. Include secure configuration/certificate/key recovery inventory and independent secret continuity procedure; no plaintext secrets in manifest. Retention must target only verified backup directory and must not remove the sole usable recovery point or active restore inputs. Keep pre-upgrade backup until recovery acceptance. Restore to fresh isolated target first; verify checksum, transactionally restore, readback UUIDs and functional login/token policy; avoid simultaneous active duplicate signing identities. Never overwrite active database by default. On approved recovery account for retired users, secret rotations and revoked identities since backup; no blind reactivation. Measure end-to-end recovery including readiness and verification, not SQL duration alone. Alert on failed or missed daily backup; RPO target not guaranteed until demonstrated.

## 3. Controlled update

Approved reference Keycloak 26.8.1; pin version, never latest; no automatic updates. Monitor vulnerabilities regularly; exact review cadence not yet decided. Validate release compatibility and migration path, image provenance and target PG version; qualify in isolated STAGING on a backup copy. Capture baseline UUIDs and credential continuity without exposure, require pre-upgrade backup and restoration evidence, verify health, issuer/JWKS, roles/scopes, token and representative backend behavior. Production requires explicit human approval and maintenance window. Do not assume image rollback alone can reverse schema migration: use compatible old image and verified pre-upgrade DB restore when required, assess loss/reconciliation of subsequent operations. No actual update executed in KCI-06. No automated rollback of active production data without approval.

## 4. Governance

Apply existing contract registry and local-only approval limits. No new contracts, permissions, dependencies, CI/CD or production changes approved by this document. KCI-07 automates the ten existing operations; KCI-08 qualifies clean-room reconstruction and final acceptance. Production NO-GO until required gates and human decision. See `KCI07_HANDOFF.md` for execution scope and open reserves.
