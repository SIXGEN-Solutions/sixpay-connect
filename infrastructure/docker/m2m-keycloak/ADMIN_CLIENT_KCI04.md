# KCI-04D — Technical IAM administrator

Reference revision: 4a1f6918cfd3bd2010ea0c8aee54766c0297bdf7.

This operation is qualified in an isolated HTTPS loopback laboratory only. The
same Python code is portable to Windows and RHEL with Python 3.9+; remote
production origin, TLS/network approval, effective privilege approval and full
installation-guide consolidation are separate gates. Do not loosen TLS or MFA.
No deployment or backend flag activation is authorized by this document.

| Control | Policy | Qualification |
| --- | --- | --- |
| Realm, origin, realm/master IDs | Explicit arguments; realm matches KCI-04B policy | Lab |
| Client ID | Explicit argument, checked against approved client identity | Approved orientation |
| Confidential client / service account | Enabled; interactive flows disabled | KCI-03 reuse |
| Client creation | Disabled until configured and checked; never reenable existing disabled client | Approved |
| Direct/effective realm-management roles and scope mappings | manage-clients, query-clients, view-clients only | Local qualification; production approval pending |
| Native inherited roles | Default realm role and limited account roles only; no other client roles | Verify; no repair |
| Payment scopes / audience / offline access | Not granted | Verify |
| Secret | Existing preserved; no logging, rotation or export | Approved D06 |
| TTL, signing and session policy | Unchanged | KCI-04E |
| Vault | Deferred; restricted storage per contract | KCI-07 |

Use the existing permanent master administrator. Keep the provider backup and
exclusive operator window. The script uses KCI-04C FreshAPI, KCI-04B policy and
KCI-03 technical bootstrap. Do not bypass the loopback guard or enable password
grant if disabled. No automatic retry or remote rollback: a failed mutation
may leave a disabled or partially configured client; stop and inspect before
any manual repair. An activation followed by failed verification also requires
operator intervention. An existing disabled client is never automatically
reactivated. The token payload inspection is not independent cryptographic JWT
validation; HTTPS and provider responses are used for these lab checks.
`manage-clients` is realm-wide; read-only cross-realm denial is not proof of
complete confinement. No mutation probe is included. A successful verify is not
production authorization. Full integration and negative mutation qualification
remain subject to approval and KCI-04G/KCI-05/KCI-06.

## Commands

Run from infrastructure/docker/m2m-keycloak. Windows: replace `python3` with
`py` and use PowerShell argument syntax. Linux/RHEL: use an installed supported
Python 3.9+ interpreter. Never place credentials in arguments or shell history.

```bash
python3 scripts/bootstrap_admin_client.py --base-url "$KC_ORIGIN" --ca-file "$KC_CA" --operator "$KC_OPERATOR" --realm "$KC_REALM" --realm-id "$KC_REALM_ID" --master-id "$KC_MASTER_ID" --client-id "$KC_ADMIN_CLIENT" --dry-run
```

Replace `--dry-run` by `--apply` after review and backup, then `--verify`, then
`--apply` again (must report UNCHANGED). Record client and service account UUIDs;
independently verify historical secret continuity using the existing authorized
secret after restart, without logging it. Re-run verify after container
recreation and compare UUIDs. For existing compliant clients verify and dry-run
perform reads and token acquisitions, never administrative mutations. Negative
credential probes may generate expected security events; use the lab only.

The historical KCI-03 CLI still defaults to its fixture realm (read from JSON);
its explicit --realm cannot select another realm. The verifier accepts --realm,
--client-id and --ca-file. KCI-04B/C still bind to their approved policy and
laboratory topology; full generic production installation is not yet delivered.

```bash
python3 -m unittest discover -s tests -p 'test_bootstrap_admin_client.py' -v
python3 -m unittest discover -s tests -p 'test_*.py' -v
```

No new runtime dependencies, backend changes, contract changes, or CI changes.
