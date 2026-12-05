#!/usr/bin/env python3
"""Local PROV-4C.6: verify Keycloak overlap; separately attest actual adoption in Vault.

--verify: read-only, checks current/pending from Vault using SIXPAY AppRole and
authenticates both at Keycloak. --attest: only after independently confirmed
partner adoption, creates an attestation with the DISTINCT Vault admin token.
Never displays or persists credential values. No retry of mutating requests.
"""
import argparse
import base64
import json
import sys
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import Request, build_opener, ProxyHandler
from urllib.error import HTTPError, URLError

CLIENT = "sixpay-m2m-prov4c6-lab-01"
PARTNER = "TRESOR-INS-2026"
CORRELATION = "prov4c6-lab-rotation-01"
VAULT = "http://127.0.0.1:8200"
KC_TOKEN = "http://127.0.0.1:8180/realms/sixpay-m2m-local/protocol/openid-connect/token"

class Error(Exception):
    pass

def env_values(path):
    if not path.is_file():
        raise Error("Private .env.runtime not found")
    found = {}
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            key, value = line.split("=", 1)
            found[key.strip()] = value.strip().strip('"').strip("'")
    return found

def require(source, name):
    value = source.get(name)
    if not isinstance(value, str) or not value:
        raise Error("Missing local configuration: " + name)
    return value

def urlpart(raw):
    return base64.urlsafe_b64encode(raw.encode("utf-8")).decode("ascii").rstrip("=")

def request(url, *, method="GET", jsonbody=None, form=None, headers=None, accepted_errors=()):
    data = None
    h = {"Accept": "application/json"}
    h.update(headers or {})
    if jsonbody is not None:
        data = json.dumps(jsonbody, separators=(",", ":")).encode("utf-8")
        h["Content-Type"] = "application/json"
    elif form is not None:
        data = urlencode(form).encode("utf-8")
        h["Content-Type"] = "application/x-www-form-urlencoded"
    opener = build_opener(ProxyHandler({}))
    try:
        with opener.open(Request(url, data=data, headers=h, method=method), timeout=10) as response:
            body = response.read()
            return response.status, json.loads(body) if body else {}
    except HTTPError as ex:
        if ex.code in accepted_errors:
            return ex.code, {}
        raise Error("HTTP " + str(ex.code) + " from local " + ("Vault" if ":8200/" in url else "Keycloak")) from None
    except (URLError, OSError, ValueError, TimeoutError):
        raise Error("Local provider unavailable or response invalid; if a POST was attempted its result may be uncertain") from None

def auth_vault(v):
    _, data = request(VAULT + "/v1/auth/approle/login", method="POST",
                      jsonbody={"role_id": require(v, "SIXPAY_VAULT_ROLE_ID"),
                                "secret_id": require(v, "SIXPAY_VAULT_SECRET_ID")})
    token = data.get("auth", {}).get("client_token")
    if not token:
        raise Error("Vault AppRole login failed")
    return token

def credential_path():
    return ("/v1/secret/data/sixpay/m2m/credentials/"
            + urlpart(PARTNER) + "/" + urlpart(CLIENT))

def adoption_path():
    return ("/v1/secret/data/sixpay/m2m/adoptions/"
            + urlpart(PARTNER) + "/" + urlpart(CLIENT) + "/" + urlpart(CORRELATION))

def read_credential(token):
    _, outer = request(VAULT + credential_path(), headers={"X-Vault-Token": token})
    try:
        fields = outer["data"]["data"]
        version = outer["data"]["metadata"]["version"]
    except (KeyError, TypeError):
        raise Error("Unexpected Vault credential document") from None
    if (fields.get("client_id") != CLIENT or fields.get("partner_identifier") != PARTNER
            or fields.get("pending_correlation_id") != CORRELATION or not fields.get("pending_secret")
            or not fields.get("current_secret") or fields["pending_secret"] == fields["current_secret"]):
        raise Error("Unexpected Vault credential identity or pending state; stop before attestation")
    return fields, version

def token_works(secret):
    auth = base64.b64encode((CLIENT + ":" + secret).encode("utf-8")).decode("ascii")
    code, payload = request(KC_TOKEN, method="POST",
                            form={"grant_type": "client_credentials"},
                            headers={"Authorization": "Basic " + auth},
                            accepted_errors=(400, 401))
    return code == 200 and isinstance(payload.get("access_token"), str) and bool(payload["access_token"])

def verify(token):
    fields, version = read_credential(token)
    print("[OK] Vault pending document for expected client, partner and correlation; version=" + str(version))
    if not token_works(fields["current_secret"]):
        raise Error("Old/current secret does not authenticate")
    print("[OK] Existing Keycloak secret authenticates")
    if not token_works(fields["pending_secret"]):
        raise Error("New/pending secret does not authenticate")
    print("[OK] Pending Keycloak secret authenticates")
    print("[PASS] Keycloak overlap and Vault pending verified; NO adoption attested")
    return fields

def attest(v, token):
    verify(token)
    admin = require(v, "SIXPAY_VAULT_ADOPTION_ADMIN_TOKEN")
    print("[NOTICE] A token test proves provider acceptance, NOT actual partner adoption.")
    print("[NOTICE] Confirm independently that the laboratory partner has securely received and configured the pending secret.")
    confirm = input("If actual laboratory adoption is confirmed, type 'ADOPTED " + CLIENT + "': ")
    if confirm != "ADOPTED " + CLIENT:
        raise Error("Confirmation mismatch; no mutation")
    actor = input("Adopting laboratory operator ID (non-empty, no secret): ").strip()
    if not actor or len(actor) > 100 or any(ord(c) < 32 for c in actor):
        raise Error("Invalid operator identifier")
    payload = {"options": {"cas": 0}, "data": {
        "client_id": CLIENT, "partner_identifier": PARTNER,
        "correlation_id": CORRELATION, "adopted": True, "adopted_by": actor
    }}
    # EXACTLY ONE mutative request. Do not retry in unknown outcome.
    request(VAULT + adoption_path(), method="POST", jsonbody=payload,
            headers={"X-Vault-Token": admin})
    # Read using limited application token, which can read adoption but not write it.
    _, record = request(VAULT + adoption_path(), headers={"X-Vault-Token": token})
    data = record.get("data", {}).get("data", {})
    if (data.get("client_id") != CLIENT or data.get("partner_identifier") != PARTNER
            or data.get("correlation_id") != CORRELATION or data.get("adopted") is not True
            or data.get("adopted_by") != actor):
        raise Error("Attestation write outcome unconfirmed; inspect Vault, do not retry blindly")
    print("[PASS] Independent Vault administrator adoption attestation committed and read back")

def main():
    p = argparse.ArgumentParser()
    p.add_argument("--lab-dir", type=Path, required=True)
    g = p.add_mutually_exclusive_group(required=True)
    g.add_argument("--verify", action="store_true")
    g.add_argument("--attest", action="store_true")
    args = p.parse_args()
    values = env_values(args.lab_dir / ".env.runtime")
    app = auth_vault(values)
    if args.verify:
        verify(app)
    else:
        attest(values, app)

if __name__ == "__main__":
    try:
        main()
    except (Error, KeyboardInterrupt) as exc:
        print("[BLOCKED] " + (str(exc) if isinstance(exc, Error) else "Interrupted"), file=sys.stderr)
        sys.exit(1)
