# Local M2M administration service account

Scope: Keycloak 26.8.1, isolated `sixpay-m2m-local` laboratory only. The existing realm import remains a demonstration fixture, not a privileged-account bootstrap. No production authorization. The Administration outbound contract and registry retain their authority.

## Initial setup (explicit IAM operator action)

Use a dedicated authorized IAM operator session. Do not recreate an existing client, overwrite a realm or reset a volume. If the client already exists, inspect and reconcile it through the authorized operator procedure. Preserve all existing managed client identities and audit evidence.

1. In the dedicated realm, create OpenID Connect client `sixpay-m2m-admin` only if absent. Enable client authentication and service accounts. Disable authorization services, Standard flow, implicit flow, direct access grants, token exchange, JWT authorization grant, device authorization and CIBA. Leave redirect URIs and web origins empty.
2. In Service account roles, assign `realm-management/manage-clients`, `query-clients`, `view-clients`. Do not assign realm-admin or general user/realm management. Review inherited roles; do not change global default roles as part of this procedure.
3. In Client scopes > Setup, remove all default and optional scope associations for this dedicated account only, including `offline_access`. Retain the dedicated scope. Never delete realm-wide scopes.
4. In the dedicated scope > Scope, set Full scope allowed to Off and explicitly map only the three realm-management roles above. Inspect inherited mappings as well. No dedicated protocol mapper is needed for the validated local configuration. Do not add Payment scopes or audience mappers to this administrative client.
5. Obtain the client secret through the authorized IAM interface. Supply it through the existing externalized backend settings (`sixpay.administration.keycloak.admin-client-id`, `.admin-client-secret`, `.realm`, `.base-url`). Never commit a secret or expose raw provider representations, tokens or credentials in terminal output, screenshots, audit or support chat.
6. Restart the backend after credential adoption. Run the read-only verifier from this directory in an interactive terminal:

```powershell
py verify_admin_hardening.py
```

The verifier uses loopback only, no proxy or redirects, and masks input. It performs token requests and GET operations only; it prints checks, not bodies. Exit 0 = all implemented checks passed; 1 = failed check; 2 = communication/representation blocker or invalid invocation. It does not inspect the entire realm, prove inter-realm isolation, or validate mutations. A fresh token must be used for each configuration change.

7. Use a fresh disposable client through Angular to provision disabled, activate, grant payment.read and payment.initiate, remove payment.read, revoke and verify Keycloak, PostgreSQL, D12 and Security audit. Stop on uncertain results; no blind retries, forced SQL status changes or recreation of missing managed clients.

## Secret rotation and incident response

The local account was observed with a seven-day current-secret lifetime and a one-hour overlap after rotation; these are observations, not new global policy. Confirm actual policy before use. Schedule renewal before expiry. Regenerate once, adopt the new value securely, restart and prove backend access, invalidate the rotated secret, then prove the new secret succeeds and old secret fails. Existing JWTs may remain valid until expiry. Do not share the raw GET client response; it may contain the client secret. If exposed, treat it as compromised and rotate again. Never use a production credential in this laboratory.

## Recorded local validation

On December 7, 2026 (December 8 UTC), the operator confirmed rotation and rejection of the two previously exposed secrets, removal of Standard flow and offline_access, restriction to three explicit role scope mappings, HTTP 200 client lookup and HTTP 403 users lookup, and rejection of offline_access with invalid_scope. A fresh client `sixpay-m2m-hf1-validation-01` completed provisioning, activation, grant, withdrawal and revocation; Keycloak disable was confirmed by the operator. SQL evidence showed policy version 2 CONFIRMED, desired/effective payment.initiate, disabled/revoked Security link, durable revocation barrier, five COMPLETED D12 operations and nine audit events. This is local evidence, not production signoff. The verifier added here has not yet run against that realm.

## Remaining risks

`manage-clients` is realm-wide and can expose privileged client representations; role scope mappings do not enforce the SIXPAY managed marker in Keycloak. Production IAM approval, least-privilege evaluation, inter-realm tests, secret lifecycle and persistent Keycloak storage/backup remain open. The three historical unresolved revocations must be preserved for controlled reconciliation. The existing disposable Compose stack has no persistent database; never recreate it merely to apply this runbook to a live laboratory.

Reference: https://www.keycloak.org/docs-api/26.8.1/rest-api/ (operator verification only; no change to the SIXPAY provider contract).


## Independent evidence required for emergency revocation reconciliation

The strict Administration proof path is not an operational reconciliation API.
Before an independent corroboration source can be qualified, a distinct
existing authorized IAM operator must establish the actual instance and realm,
current effective permissions/visibility of the runtime service account over
the target client population, and exclusion of concurrent external IAM changes.
The existing `verify_admin_hardening.py` is useful as a fresh preliminary check,
but does not establish target-population visibility or independent provenance.
A successful self lookup or an empty target response is insufficient.

Use only already authorized read access in the isolated lab. Compare the exact
clientId observation from independent authorized IAM access with the runtime
account's exact lookup. If present, require one managed client, explicit boolean
false and the same UUID in the direct read; verify that UUID against independent
historical ownership evidence, not only against the current representation.
If absent, confirm independently that the target population is visible and the
exact target really is absent. If the independent evidence is missing, filtered,
ambiguous, contradictory, stale, or historical ownership cannot be confirmed for
a present client, refuse. Do not recreate, disable, repair or otherwise mutate
clients, roles or realm configuration to obtain proof.

Retain only non-secret evidence and its reference, bound to the exact execution,
origin, realm, admin client, target and D12 claim; never raw responses, bearer
tokens, secret values or credentials. The current port deliberately cannot
consume a pasted report, arbitrary evidence UUID or checkbox as proof. Its
trusted runtime source is not implemented yet; do not turn diagnostic reports
into runtime approval. The three historical incidents remain untouched. No
production signoff.

## REC-01B — Product-oriented reconciliation

The approved product target is the existing SIXPAY Angular M2M administration
screen. The earlier D3A.1/C.1 isolated-maintenance plan is superseded as a target
for revocation; the existing runtime remains restricted until replacement and
qualification. This does not change activation recovery or authorize operations.
See `documentation/architecture/security/m2m-entitlements.md` for current target,
cleanup sequence and gates.

For local qualification, preserve existing realm storage and historical clients.
Inventory all internal/external target writers, including direct IAM, scripts,
valid credentials and in-flight requests. Demonstrate authoritative visibility,
historical UUID ownership, negative access controls and target fencing through
TX2 commit. Do not assume loopback, D12 or a process lock proves external fencing.
No new role grant, realm recreation, secret rotation, SQL repair, or historical
incident action is authorized by this document. Use disposable fixtures and
separate authorization for mutations. If guarantees are unavailable, refuse.

The nominal target is list -> diagnostic -> explicit ADMIN confirmation ->
reconciliation -> refreshed state and audit in Angular. No DBA or manual IAM
consultation is required in that nominal path. On uncertain outcome, refresh
persisted state and diagnose before any explicit reclaim; no automatic retry.
No secret, token, raw provider response or production data in reports. Production
remains NO-GO until separately approved after integrated qualification.

## Operational handoff — Revocation reconciliation

The SIXPAY Angular M2M administration page is the supported read-only operational entry point for unresolved or interrupted revocation incidents.

The local integrated validation confirmed the real ADMIN session, persistent incident listing, filtering, pagination, diagnostic retrieval and disabled reconciliation action. PostgreSQL snapshots and Keycloak observations remained unchanged during the validation.

Three historical incidents remained unresolved at the time of qualification. All backend provider observations were UNKNOWN.

### Operator procedure

1. Sign in to SIXPAY using an authorized human ADMIN session.
2. Open the existing M2M administration page.
3. Locate the incident using its exact client or partner identifier.
4. Inspect and refresh its diagnostic.
5. If reconciliation is unavailable or the provider observation is UNKNOWN, stop the execution workflow and escalate to the IAM and security owners.

An UNKNOWN observation does not prove that the client is absent. An empty provider lookup does not establish authoritative absence.

The operational owners must establish the actual realm and instance, authoritative visibility, historical ownership where applicable, and continuous exclusion of competing target mutations through the physical finalization commit.

Operational documentation and manually supplied evidence do not replace the trusted runtime evidence source required by the application.

Do not enable maintenance solely to bypass the disabled action. Do not force SQL states, recreate historical clients, expand permissions, discard audit evidence or automatically retry uncertain operations.

Any future historical reconciliation requires separate authorization and successful runtime qualification of the existing admission and evidence requirements.

The existing Keycloak and PostgreSQL environments must be preserved.

Technical delivery is complete within the validated read-only scope. Operational reconciliation remains blocked. Production reconciliation remains NO-GO.