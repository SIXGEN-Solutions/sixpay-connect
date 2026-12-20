# PROV-4C.3 — Emergency revocation, local implementation limits

- Security `emergency_revoked=true` is a durable, row-lock-protected denial barrier.
  `enable()` refuses a revoked association. There is **no unblock API** in this lot.
- Administration reserves a permanent operation claim per client. A failed request
  remains reserved: no automatic retry, compensation or ad hoc SQL reset.
- The Security mutation and audit share a transaction. A disabled association also
  receives a fresh `M2M_LINK_DISABLED` audit with outcome `REVOKED` when confined.
- Keycloak disable occurs only after Security containment is confirmed. If Keycloak
  times out or fails, the incident remains non-complete and access remains blocked.
- A previously-running activation can still complete a remote Keycloak write; the
  Security row barrier prevents a local authorization re-enable. If the provider
  becomes enabled afterwards, manual diagnostics are mandatory.
- A new activation must not bypass the Security revocation barrier. No rotation
  is implemented here. End-to-end Payment preissued JWT deny proofs on all five
  M2M routes and real gateway mTLS remain outstanding.
- The contract's `200` only confirms current Keycloak + Security disabled reads;
  it does **not** certify all in-flight requests have stopped or production readiness.
- Lab only. No credentials/JWTs in logs. Production stays NO-GO.
