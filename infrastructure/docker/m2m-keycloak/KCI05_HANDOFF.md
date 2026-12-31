# SIXPAY CONNECT — KCI-05 handoff

Date: 2026-12-13. Proposed local qualification sequence, not authorization to change security policy, contracts, flags or deploy production. Prior qualification reference `0751887a09b50da384285b9a8e3a80a42f2a9f8b`, observed branch `feat/repository-baseline-consolidation-cucumber`. Reconfirm selected revision and inspect differences at KCI-05 start; never derive authority from this handoff. Context reservation INCOMPLETE_CONTEXT (mandatory sources retrieved, exhaustive review not attested).

## Starting state

Read [KCI-04G report](KCI04G_QUALIFICATION_REPORT.md) and [open follow-ups](KCI-04G-FOLLOWUP-01.md). Local realm `sixpay-m2m` UUID `b53599e0-a33c-46fb-a359-34337e3e5359`, master UUID `7ade744a-fed1-4804-9a21-2a1999f17d64`, admin client `sixpay-m2m-admin` UUID `f38882c5-c4fd-488a-a517-ec19ce936b30`, service account `fea615d7-4e65-4ec4-a261-f4498d66722f`. Operator `sixpay-iam-admin`, separate from runtime account. Keycloak 26.8.1 HTTPS loopback port 8543, persistent PG 15.19. Final Verify exit 0, VERIFIED, 303 requests, zero writes. Baseline backups outside Git. No need to repeat G.1–G.6. Preserve this state and original lab. Do not use `--expect-absent` again. Initial bootstrap is intentionally restricted to realm without partner clients; after provisioning a partner, do not expect that initial-installation Verify to accept the expanded realm.

## Authoritative inputs to reopen

Follow AGENTS.md, ENGINEERING_CONTEXT.md, manifest alwaysLoad, master prompt last. Then inspect current implementation, tests and relevant active contracts. Key references:

- `infrastructure/docker/m2m-keycloak/KCI04A_IAM_MATRIX.md`, `IAM_BOOTSTRAP_KCI04.md`, `ADMINISTRATION_IAM_RUNBOOK.md`, `OAUTH_POLICY_KCI04.md`.
- `documentation/contracts/CONTRACT_REGISTRY.yaml` and `documentation/contracts/external/keycloak-m2m-client-administration-integration-v1.md`. Registry flags and local-only approval limits must be confirmed; no contract expansion implicit.
- `documentation/architecture/security/m2m-entitlements.md`, `documentation/architecture/security/prov-2b-keycloak-admin-adapter.md`.
- `backend/administration/src/main/java/com/sixpay/administration/infrastructure/keycloak/KeycloakM2mClientAdministrationAdapter.java` and `KeycloakM2mAdminConfiguration.java` in same directory.
- `backend/security/src/main/java/com/sixpay/security/infrastructure/authentication/machine/M2mJwtAuthenticationFilter.java`, `backend/bootstrap/src/main/java/com/sixpay/bootstrap/integration/partner/PartnerM2mProvisioningWiringConfiguration.java`, relevant application profiles and tests. Use existing partner, administration and security public surfaces; no cross-module infrastructure access.

## Proposed execution order (validate against actual implementation)

| Step | Goal | Acceptance evidence |
|---|---|---|
| 1. Preflight | Inspect existing backend configuration, lifecycle endpoints/contracts, flags, TLS trust and local test data; choose isolated test partner identities | Selected revision, approved operations, separate lab, no secret in logs, no new permission or endpoint |
| 2. Credential adoption | Use existing externalized Administration runtime settings; secure admin secret under D06 | Runtime token acquisition and exact lookup; no secret exposed or rotated; existing CA trust and origin verified |
| 3. Provisioning | Exercise existing managed-client creation workflow, not console creation | Exact clientId/UUID and ownership marker, initially disabled, no Payment default/optional scopes, no interactive flows; dedicated audience mapper; no token before authorized activation |
| 4. Activation and entitlements | Use approved existing lifecycle and durable entitlement coordination | Active Partner and Security binding, confirmed desired/effective policy; exact optional scope association, no extra grant; remove before add; no repair or bypass |
| 5. Real token proof | Obtain partner client_credentials token through approved workflow and validate through real backend | Signature verification via trusted JWK, exact issuer, time validity, TTL 300 s expected, RS256, aud contains approved sixpay-api (not necessarily unique), stable azp, expected scopes, no refresh token; do not confuse JWT header or introspection with backend signature proof |
| 6. Negative and isolation | Demonstrate rejection for wrong audience/issuer/signature/expired token, wrong or withdrawn scope, disabled/revoked identity, cross-partner access and non-confirmed authorization where applicable | Actual backend behavior against approved contracts; strict entitlement checks fail closed; no bypass via cached JWT, provider or Security errors; no raw tokens in evidence |
| 7. Lifecycle and evidence | Demonstrate approved withdrawal and revocation on test identities only, preserve historical revoked clients, consolidate proof | No reactivation or blind retry; record non-secret IDs, state transitions, exit codes, relevant audit references; compare with existing tests; no production GO |

The exact subdivision and executable endpoints must be taken from current approved sources; this is a proposed sequence, not new business requirements. Do not create a partner manually in Keycloak as a shortcut. No new privilege, global/default Payment scope, shared audience mapper, or secret rotation is part of this handoff. `manage-clients` is realm-wide; residual production risk remains. Automated rotation/Vault not an MVP prerequisite under D06; existing disabled flags and workflow preserved.

## Runtime configuration candidates (inspect before use)

Existing properties include `sixpay.administration.keycloak.enabled`, `.base-url`, `.realm`, `.admin-client-id`, `.admin-client-secret`, `.audience` under that prefix; `sixpay.security.m2m.enabled`, `.issuer-uri`, `.jwk-set-uri`, `.audience`, `.strict-entitlements-enabled`; `sixpay.administration.m2m-entitlements.enabled`. Local audience `sixpay-api`; match Administration and Security. Historical overlay points to port 8180; do not reuse it blindly. Resolve HTTPS issuer/JWK and trust settings from actual code and discovery; never disable verification. Use approved local runtime configuration and seek decision for any unapproved security/flag changes. No credentials in command arguments or reports. Preserve externalized secret storage; verify effective permissions in KCI-07.

## Validation strategy

Reuse already successful admin negative tests and bootstrap evidence; no repeated integrated Apply. Start with targeted adapter/security tests, then real isolated backend/provider integration and relevant broader gates. Candidate existing tests from matrix: KeycloakM2mClientAdministrationHttpTest, KeycloakM2mEntitlementProjectionHttpTest, M2mJwtAuthenticationFilterTest, M2mJwtStrictEntitlementFilterTest, M2mStrictRuntimeConfigurationTest. Mocked JwtDecoder is not real cryptographic proof. Record actual command exits; distinguish environment blockers from repository failures. No deployment or commit/push without explicit authorization. Stop on unknown provider write outcome; exact read/reconciliation only under approved contract.

## Exit decision

Recommend starting KCI-05 preflight, not automatic execution of mutations. G.4 secret continuity is deferred but remains required for full acceptance; use follow-up register and avoid unnecessary repeated campaigns. Remote TLS/mTLS, RHEL, effective production privileges, operational storage/renewal, restoration and fresh one-shot bootstrap remain separate gates. Production NO-GO.
