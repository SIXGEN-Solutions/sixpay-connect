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

## V3.03D.3A.1 — Independent evidence qualification preparation

The project owner approved D3-D01–D3-D08 design orientations only. Do not create
accounts, grant roles, rotate credentials, change network rules, stop services,
modify clients or enable maintenance under this documentation approval alone.
Obtain separate operational authorization for each required change. Preserve
existing realm storage, historical clients and audit; no volume reset.

### D3B.1 — Read-only IAM qualification plan

1. Record actual Keycloak version, origin, realm identity and the approved runtime
   identity; verify the independent operator identity and existing authorization.
   Do not expose credentials or raw representations. The version in this runbook
   is a reference, not a fresh observation.
2. Review effective roles, inheritance, scope restrictions and population
   visibility of both identities, using only existing authorized read access.
   The hardening verifier is preliminary diagnostic evidence only.
3. Establish the basis for full target visibility, not merely a successful self
   lookup or agreement on one visible client. If unavailable, record BLOCKED.
4. On already authorized disposable fixtures, plan exact ABSENT and DISABLED
   comparisons, historical UUID provenance, wrong realm, filtered visibility,
   duplicate/contradictory results and provider failures. Do not use the three
   historical incidents for qualification. Creating or changing fixtures and
   attempting mutation/secret-access negative probes require separate approval.
5. Record least-privilege candidates, missing access, and the proposed negative
   checks for review. No new grant is authorized; if existing access is
   insufficient, stop and request a decision. Do not broaden the runtime account.

### D3C.1 — Maintenance exclusion qualification plan

Inventory all SIXPAY instances, restart supervisors, scheduled jobs, in-flight
requests, provisioning/adoption/activation/recovery/entitlement/rotation/revocation
paths, external scripts, IAM operators and other possible writers. Identify
which controls prevent new writes and restarts, including existing valid tokens.
The maintenance flag alone is not an isolation guarantee. Prepare an approved
stop/drain and isolation plan, independently verify it, and prove that the
exclusive recovery lease can hold exclusion through actual TX2 commit. Do not
execute any stop, restart, configuration or IAM action under D3A.1 approval.
A lost guarantee blocks finalization; exact interrupted-version diagnosis is
required before explicit reclaim. No expiry-based takeover.

### Evidence checklist and release gates

For each future qualified execution retain a non-secret reference, provenance,
origin/realm, runtime and independent identity references, exact target and
operation/version, execution nonce, observation time, visibility basis,
confinement, historical UUID evidence where required, and exclusion evidence.
Use protected storage with independently verifiable integrity and controlled
retention; the concrete storage and trust mechanism must be approved first.
Never store raw Keycloak payloads, tokens or secrets. Reports and operator
attestations alone must not be wired into runtime proof ports.

All real-lab qualification gates remain OPEN: IAM visibility and least privilege,
negative controls, historical ownership, complete writer inventory, continuous
exclusion, loss/concurrency tests, and both confinement outcomes on disposable
clients. D3.4 must consolidate applicable non-regression results and obtain
explicit local signoff before V3.04A. No historical incident action or production
deployment is authorized. D3A.1 is documentation only.
