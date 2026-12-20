# PROV-2B — Keycloak Admin adapter technical note (proposed)

Status: implementation subject to approved contract generation policy.

- Only the Administration module owns the Keycloak HTTP provider-specific adapter.
- The outbound port has no REST controller. Future PROV-3 must supply the orchestration and business ownership proof.
- Bean remains disabled unless `sixpay.administration.keycloak.enabled=true`.
- Required Spring properties when enabled: `sixpay.administration.keycloak.base-url`, `.realm`, `.admin-client-id`, `.admin-client-secret` (secret injected via secret management, **never committed**).
- HTTPS enforced except loopback-only HTTP in local sandbox.
- The adapter may only disable clients bearing its provider-side marker `sixpay.prov2.managed=true` (defence in depth; not cryptographic ownership proof).
- `manage-clients` may administer all clients in its realm. The realm must contain only SIXPAY-owned M2M clients and production exposure must be reviewed by IAM.
- New clients start disabled. No Payment grant or partner mapping.
- On uncertain POST/PUT outcome: read state only, never blind retry.
- Non-sensitive projection only. No token/secret logging, no external provider payload escaping.
- The settings and adapter have **not been compiled or runtime-tested by this script**; run gates before commit.
- External negative tests (403 inter-realm, inherited scopes, permission to administer unrelated realm) and contract approval remain required.
