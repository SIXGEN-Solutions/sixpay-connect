# KCI-06 — configuration candidate (not deployed)
Reference: 76660a0d6193f1f9ba0882a24f1de0b0198acc97. Preserve existing common, postgres and production Compose files and all current lab identities/volumes. Source: G721 runbook public OAuth allowlist, KCI-02–05 persistent HTTPS stack. New overlay adds proxy headers and a private IAM network alias; no realm or role mutation. No production flags enabled. The old VPS is lost; this is a reconstruction, not an exact copy.

## Values to provision
- Native Caddy: public certificate chain and key for iam-sandbox.laregionalebank.com; upstream CA bundle; Keycloak server certificate chain/key with same DNS SAN, trusted by Caddy and SIXPAY JVM. The two TLS certificates may be distinct. No insecure TLS settings. Example Caddy file paths must be provisioned with service-readable permissions. Do not copy historical IPs or keys.
- Choose approved external PostgreSQL network and private IAM network. Do not attach backend to the IAM database network merely to access Keycloak. The private IAM network is for authorized backend and Keycloak only; its alias must not conflict with other workloads. Confirm Caddy source IP as seen by Keycloak (Docker NAT may change loopback); set exact trusted address, not 0.0.0.0/0. Do not accept forwarded headers from arbitrary clients. Caddy should remain the sole public proxy; no untrusted proxy in front without explicit review.
- Docker PG qualification: existing private PG DNS alias and dedicated DB/role. Native PG production: same configuration with private reachable DNS/IP, approved listen_addresses, pg_hba.conf, firewall, TLS policy and version. External network remains required even with native PG; it must permit routing to the native host. Do not create or expose a database automatically. Verify DB TLS requirements before production; this overlay does not enforce DB certificate validation.
- Private backend accesses Keycloak directly via DNS alias port 8443. Public issuer remains port 443; JWKS URI may be private. Ensure JVM CA trust, preserve Regional SSL bundle. Confirm exact runtime variable mapping on selected revision before adoption. Keep existing enable flags unchanged. Public Caddy routes do not expose admin, master, health or metrics. Human admin access requires an approved private path (e.g. restricted private ingress/split DNS); this candidate intentionally does not expose a new admin listener. Browser admin login is not yet qualified. Do not use public Caddy route for admin REST.

## Validation (no start or deploy)
Place files via supplied installer into config/kci06/ and use private dotenv path. From infrastructure/docker/m2m-keycloak, PowerShell:
```
$Compose = @('-p','sixpay-keycloak-kci06','--env-file',$PrivateEnv,'-f','docker-compose.common.yml','-f','docker-compose.postgres.yml','-f','docker-compose.production.yml','-f','config/kci06/docker-compose.kci06.yml')
docker compose @Compose config --quiet
Write-Host "KCI06 COMPOSE EXIT CODE: $LASTEXITCODE"
py -m unittest discover -s tests -p 'test_*.py' -v
Write-Host "KCI06 PYTHON EXIT CODE: $LASTEXITCODE"
```
$PrivateEnv must point to an existing private populated file; no secrets printed. Do not use the existing KCI04G project or volume for a new environment. Native Linux Caddy validation after certificates provisioned: `sudo caddy validate --config /path/to/candidate/Caddyfile --adapter caddyfile`. Do not reload or deploy without approval. Verify HTTPS with trusted CA and correct SNI, discovery issuer, JWKS, token acquisition, public /admin/ and /health/ready refusal, private admin access, no public 9000 or PostgreSQL. Test only new affected paths; preserve prior qualification. Actual Caddy/Compose/runtime tests not run by artifact author. Full production GO remains blocked.

## Scope limits
The overlay is a candidate, not a production signoff. Exact private network, human administration route, certificates and database TLS policy remain deployment parameters/decisions. Backup policy and update strategy still to approve in KCI-06; automation KCI-07. No role, Java, contract or migration change. No actual deployment or secret generation.

## Explicit IAM administrative target profiles (KCI-06)

The original invocation without `--environment` keeps the historical loopback
origin guards, including the fixed KCI-04B/C/F origin. Explicit profiles use
one shared target policy (`iam_target.py`), with HTTPS, a CA file and an
independently selected canonical issuer origin. The administrative URL always
has an explicit port and may differ from the issuer. Tokens and discovery are
checked against the expected issuer, never against a value learned from a token.
DNS results are checked before credential input and on each connection, with
numeric socket connection to the validated destination, original Host/SNI and
certificate hostname validation. No implicit proxies or redirects. No changes
to realm/client/scope/role policy, version pin or initial installation guards.
These tools do not reconcile an expanded realm or change existing secrets.

Local KCI-06 example (PowerShell, run from `infrastructure/docker/m2m-keycloak`):

```powershell
$IamTarget = @('--environment','local', '--base-url','https://iam-sandbox.laregionalebank.com:8643', '--issuer-origin','https://iam-sandbox.laregionalebank.com', '--ca-file',$CaCert)
py scripts/bootstrap_keycloak.py @IamTarget --operator kci06-bootstrap-admin --iam-user sixpay-iam-admin --dry-run
```

Use the same target options for the remaining six entry points (the standalone
hardening verifier is read-only). Retain the original script-specific arguments,
master/realm UUID checks, backup, exclusive operator window, and interactive
confirmation. For explicit Apply, type the environment/target confirmation in
addition to the original script's confirmation. An independently checked master
UUID can also be supplied locally with `--target-master-id`.

STAGING and PRODUCTION support is an execution-policy candidate, not an approval
to operate on a bank environment. The caller must use an approved private
administrative origin, the approved canonical issuer and CA, and exact allowed
RFC1918/ULA addresses (repeat `--allowed-address` for each DNS address; no CIDR).
All remote commands require `--approval-ref` from the authorized external
change process; bootstrap commands also require an independently confirmed master UUID
(`--master-id` where already available, otherwise `--target-master-id`; if both
are given they must match). Apply additionally requires `--dry-run-confirmed` and an
interactive confirmation including the environment, origin, master UUID and
approval reference. These flags are operator attestations, not a signed change
record or technical proof of a previous dry-run. External authorization,
network controls, identity and certificate lifecycle (including CRL/OCSP),
recovery/backup and admission gates remain mandatory; the current local-only
contract approval does not authorize remote IAM access. The standalone remote
hardening verifier requires the approved dedicated realm/client; it does not
have a master administrator's privileges and cannot verify the master UUID.
No actual staging/production target or secret is supplied by this patch.

After installing the patch, run `py -m unittest discover -s tests -p 'test_*.py' -v`
from `infrastructure/docker/m2m-keycloak` and
review the repository documentation/hygiene gates. Qualify the local Dry-run
before Apply. Do not use remote profiles without the separate required approval.
