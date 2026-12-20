# KCI-04E — OAuth2 and JWT policy

Reference: 77f5596307c6d635aa5fed41329a5e4e878b6136. Approved owner decisions:
realm access token 300 s, administrative override 60 s, no M2M refresh token,
RS256 subject to compatibility, 30 s M2M decoder clock skew subject to qualification.

| Policy | Implementation | Evidence remaining |
|---|---|---|
| Partner TTL 300 s | Realm setting; no partner override | Real partner token in KCI-05 |
| Admin TTL 60 s | Client attribute | Real administrative token |
| Refresh token | Explicit client_credentials.use_refresh_token=false for admin and new managed clients | Partner token proof |
| RS256 | Realm default; admin override; explicit M2M decoder | Real signed JWT proof |
| Clock skew 30 s | M2M decoder only | Java tests and integrated qualification |
| Sessions, keys, master, roles, scopes | Unchanged | Separate gates |

Run from infrastructure/docker/m2m-keycloak with Python 3.9+ (Windows `py`,
RHEL `python3`). Reuse KCI-04D arguments, explicit CA, loopback HTTPS only.

```
python3 scripts/bootstrap_oauth_policy.py --base-url "$KC_ORIGIN" --ca-file "$KC_CA" --operator "$KC_OPERATOR" --realm "$KC_REALM" --realm-id "$KC_REALM_ID" --master-id "$KC_MASTER_ID" --client-id "$KC_ADMIN_CLIENT" --dry-run
```

Review pending fields. After a verified backup and exclusive IAM window, use
--apply, then --verify, then --apply again (zero mutations expected). Verify
after container recreation. No master changes, no new role grants, no partner
creation, no secret rotation, no automatic retries. An uncertain or partial
mutation requires manual inspection. JWT header inspection is not independent
signature verification. No production authorization. Existing partner clients
are deliberately refused; migration of existing clients is not part of this lot.
The earlier lab fixture is unchanged. RHEL qualification and general remote
origin support remain separate gates. Do not rely on clock skew for renewal.
