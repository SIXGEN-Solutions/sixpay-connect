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
