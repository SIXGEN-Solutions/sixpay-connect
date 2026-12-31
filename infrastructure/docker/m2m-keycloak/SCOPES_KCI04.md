# KCI-04C — Payment scope catalog (isolated HTTPS lab only)

Reference revision: `1baa54c07fd76f66887876c4052b278eb94f4087`.
KCI04A_IAM_MATRIX.md D07/D08, REALM_KCI04.md, M2mEntitlementScope.java,
and keycloak-m2m-client-administration-integration-v1 define the boundaries.
No production authorization. The provider contract governs the backend adapter;
this is an explicit human IAM operation, not an extension of that adapter.

The five scopes are copied from the approved local fixture without clients,
secrets or mappers. Only missing scopes are created via Admin REST POST.
No PUT/DELETE, no default/optional assignments, no role or client mutation.
The adapter remains responsible for the per-client sixpay-api-audience mapper.
Native shared mappers are not removed. The verifier checks explicit SIXPAY
audience mappings in the shared catalog, not all possible effective JWT claims.

This is initial unassigned-catalog qualification, before partner provisioning.
Existing Payment associations (even intentional optional grants) cause refusal,
not removal. Do not use as a general verifier of provisioned partner realms.
Scope descriptions are carried on creation; cosmetic description drift is not
repaired. Unexpected scope attributes are refused pending provider review.
All existing client IDs, enabled states and scope associations are compared
within each apply. No secret reads or changes are required. This is not a proof
of secret equality, complete realm isolation or effective JWT claim security.

Use Keycloak 26.8.1, the isolated HTTPS lab only, a verified backup and an
exclusive IAM operator window. Never disable TLS or master authentication
controls to use the tool. Explicit historical UUIDs bind the target; obtain
those from independently recorded evidence. No automatic retry on uncertainty;
partial remote creations can remain. Inspect state independently before resuming;
never delete a scope or restore/reset a volume simply to pass the test.

From infrastructure/docker/m2m-keycloak:

```powershell
$ScopeArgs = @('--base-url','https://localhost:8543','--ca-file',"$PkiRoot\keycloak-lab-ca.crt",'--operator','sixpay-iam-admin','--realm-id',$RealmId,'--master-id',$MasterId)
py scripts/bootstrap_scopes.py @ScopeArgs --dry-run
py scripts/bootstrap_scopes.py @ScopeArgs --apply
py scripts/bootstrap_scopes.py @ScopeArgs --verify
py scripts/bootstrap_scopes.py @ScopeArgs --apply
```

Record the five scope UUIDs. The second apply must report zero administrative
mutations. After backup and selected Keycloak container recreation (no volume
removal), verify again and compare recorded UUIDs. The existing KCI-04B and
KCI-03 verification should still pass. Real JWT and least-privilege evidence
belong to KCI-04D–G/KCI-05. Negative drift tests use offline fixtures, not live
configuration tampering. No backend feature flag is enabled.

Provider reference: https://www.keycloak.org/docs-api/26.8.1/rest-api/index.html

## KCI-04C-HF01 — operator token renewal

The HTTPS lab master token lifespan is 60 seconds; a full inventory may exceed
that interval. This is a likely explanation for the observed HTTP 401, not
proof of the original token expiry. The scope tool now reads expires_in from
the existing operator login response and renews before each administrative
GET or write when its conservative monotonic deadline is reached. Each renewal
rechecks version and permanent operator privileges. No failed GET or mutation
is replayed; any residual 401 blocks execution. No realm TTL, permissions,
transport configuration or catalog assertions are changed. Verify actual token
TTL and complete the dry-run before apply. Never print credentials or tokens.
