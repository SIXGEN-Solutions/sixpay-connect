#!/usr/bin/env python3
"""PROV-4C.6 Vault local-only API bootstrap. Python standard library only."""
from __future__ import annotations
import argparse
import base64
import getpass
import json
import os
from pathlib import Path
import re
import sys
import tempfile
import urllib.error
import urllib.request

HERE = Path(__file__).resolve().parent
URL = "http://127.0.0.1:8200"
ROLE = "sixpay-m2m-rotation"
P_APPLICATION = "sixpay-m2m-rotation"
P_ADMIN = "sixpay-m2m-adoption-admin"
RUNTIME = HERE / ".env.runtime"

class LabError(RuntimeError):
    pass

def setting(name):
    for line in (HERE / ".env").read_text(encoding="utf-8").splitlines():
        if line.startswith(name + "="):
            return line.split("=", 1)[1].strip()
    raise LabError("Missing local lab setting: " + name)

def api(method, path, token=None, body=None, allowed=(200, 204)):
    data = None if body is None else json.dumps(body).encode("utf-8")
    headers = {"Content-Type": "application/json"}
    if token:
        headers["X-Vault-Token"] = token
    req = urllib.request.Request(URL + "/v1/" + path.lstrip("/"),
                                 data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=8) as resp:
            if resp.status not in allowed:
                raise LabError("Unexpected Vault HTTP status " + str(resp.status))
            raw = resp.read()
            return json.loads(raw) if raw else {}
    except urllib.error.HTTPError as exc:
        # Deliberately do not include provider body or any credential.
        raise LabError("Vault HTTP " + str(exc.code) + " on " + method + " " + path.split("/")[0]) from None
    except (urllib.error.URLError, TimeoutError, OSError):
        raise LabError("Vault unavailable at local loopback address") from None
    except (ValueError, UnicodeError):
        raise LabError("Unexpected Vault response") from None

def token_root():
    value = setting("VAULT_DEV_ROOT_TOKEN_ID")
    if not value or value.startswith("REPLACE_"):
        raise LabError("Invalid local root token")
    return value

def get_runtime():
    if not RUNTIME.exists():
        raise LabError("Run --apply first to generate the lab runtime credentials")
    result = {}
    for line in RUNTIME.read_text(encoding="utf-8").splitlines():
        if "=" in line and not line.startswith("#"):
            k, v = line.split("=", 1)
            result[k] = v
    return result

def save_runtime(values):
    text = "# Local sensitive runtime credentials. Never commit or share.\n"
    text += "".join(k + "=" + v + "\n" for k, v in values.items())
    fd, tmp = tempfile.mkstemp(prefix=".vault-runtime-", dir=HERE, text=True)
    try:
        os.chmod(tmp, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8", newline="\n") as f:
            f.write(text)
        os.replace(tmp, RUNTIME)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)

def encode(value, max_length):
    if not value or len(value) > max_length or any(ord(c) < 32 or ord(c) == 127 for c in value):
        raise LabError("Invalid identifier")
    return base64.urlsafe_b64encode(value.encode("utf-8")).decode("ascii").rstrip("=")

def ensure_bootstrap():
    root = token_root()
    mounts = api("GET", "sys/mounts", root)
    if "secret/" not in mounts:
        api("POST", "sys/mounts/secret", root,
            {"type": "kv", "options": {"version": "2"}}, (200, 204))
    elif mounts["secret/"].get("type") != "kv" or mounts["secret/"].get("options", {}).get("version") != "2":
        raise LabError("Existing secret/ mount is not KV v2; refusing to replace")
    auth = api("GET", "sys/auth", root)
    if "approle/" not in auth:
        api("POST", "sys/auth/approle", root, {"type": "approle"}, (200, 204))
    elif auth["approle/"].get("type") != "approle":
        raise LabError("Existing auth/approle is incompatible")
    for name in (P_APPLICATION, P_ADMIN):
        policy = (HERE / "policies" / (name + ".hcl")).read_text(encoding="utf-8")
        api("PUT", "sys/policies/acl/" + name, root, {"policy": policy}, (200, 204))
    api("POST", "auth/approle/role/" + ROLE, root, {
        "token_policies": [P_APPLICATION], "token_no_default_policy": True,
        "token_ttl": "15m", "token_max_ttl": "1h",
        "secret_id_num_uses": 0, "secret_id_ttl": "0"
    }, (200, 204))
    role_id = api("GET", "auth/approle/role/" + ROLE + "/role-id", root)["data"]["role_id"]
    # If already initialized and still functional, do not regenerate runtime credentials.
    if RUNTIME.exists():
        existing = get_runtime()
        try:
            login = api("POST", "auth/approle/login", body={
                "role_id": existing.get("SIXPAY_VAULT_ROLE_ID", ""),
                "secret_id": existing.get("SIXPAY_VAULT_SECRET_ID", "")})
            token = login["auth"]["client_token"]
            api("GET", "auth/token/lookup-self", token)
            admin = existing.get("SIXPAY_VAULT_ADOPTION_ADMIN_TOKEN", "")
            info = api("GET", "auth/token/lookup-self", admin)
            if P_ADMIN not in info.get("data", {}).get("policies", []):
                raise LabError("Adoption administrator token has wrong policy")
            print("[OK] Vault already initialized; retained existing local runtime credentials")
            return
        except (LabError, KeyError, TypeError):
            print("[INFO] Existing runtime credentials invalid or stale; refreshing locally")
    secret_id = api("POST", "auth/approle/role/" + ROLE + "/secret-id", root, {})["data"]["secret_id"]
    admin_token = api("POST", "auth/token/create", root, {
        "policies": [P_ADMIN], "no_default_policy": True,
        "ttl": "24h", "renewable": False
    })["auth"]["client_token"]
    save_runtime({"SIXPAY_VAULT_ROLE_ID": role_id,
                  "SIXPAY_VAULT_SECRET_ID": secret_id,
                  "SIXPAY_VAULT_ADOPTION_ADMIN_TOKEN": admin_token})
    print("[OK] KV-v2, policies, AppRole and distinct admin token configured")
    print("[OK] Sensitive runtime values saved to ignored .env.runtime (not displayed)")

def seed_current(args):
    client, partner = encode(args.client_id, 128), encode(args.partner_identifier, 64)
    value = getpass.getpass("Current Keycloak TEST client secret (hidden input): ")
    if not value or value.isspace():
        raise LabError("Empty test secret")
    path = "secret/data/sixpay/m2m/credentials/" + partner + "/" + client
    payload = {"options": {"cas": 0}, "data": {
        "client_id": args.client_id, "partner_identifier": args.partner_identifier,
        "current_secret": value, "pending_secret": "", "pending_correlation_id": ""}}
    api("POST", path, token_root(), payload, (200, 204))
    print("[OK] Initial TEST credential seeded once via KV v2 CAS=0 (secret not displayed)")

def attest(args):
    client, partner = encode(args.client_id, 128), encode(args.partner_identifier, 64)
    correlation = encode(args.correlation_id, 150)
    actor = args.adopted_by
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,149}", actor):
        raise LabError("Invalid administrator identifier")
    rt = get_runtime()
    token = rt.get("SIXPAY_VAULT_ADOPTION_ADMIN_TOKEN")
    if not token:
        raise LabError("Missing adoption admin token")
    path = "secret/data/sixpay/m2m/adoptions/" + partner + "/" + client + "/" + correlation
    api("POST", path, token, {"options": {"cas": 0}, "data": {
        "client_id": args.client_id, "partner_identifier": args.partner_identifier,
        "correlation_id": args.correlation_id, "adopted": True,
        "adopted_by": actor}}, (200, 204))
    print("[OK] Administrator adoption attestation recorded once (not a distribution operation)")

def main():
    p = argparse.ArgumentParser(description="Local disposable Vault KV-v2/AppRole setup")
    mode = p.add_mutually_exclusive_group(required=True)
    mode.add_argument("--dry-run", action="store_true")
    mode.add_argument("--apply", action="store_true")
    mode.add_argument("--seed-current", action="store_true")
    mode.add_argument("--attest", action="store_true")
    p.add_argument("--client-id")
    p.add_argument("--partner-identifier")
    p.add_argument("--correlation-id")
    p.add_argument("--adopted-by")
    args = p.parse_args()
    if args.dry_run:
        print("DRY-RUN: would ensure KV v2 secret/, AppRole, two policies and private runtime credentials")
        return
    if args.seed_current or args.attest:
        if not args.client_id or not args.partner_identifier:
            p.error("--client-id and --partner-identifier are required")
    if args.attest and (not args.correlation_id or not args.adopted_by):
        p.error("--correlation-id and --adopted-by are required for --attest")
    if args.apply:
        ensure_bootstrap()
    elif args.seed_current:
        seed_current(args)
    elif args.attest:
        attest(args)

if __name__ == "__main__":
    try:
        main()
    except (LabError, KeyError, TypeError, FileNotFoundError) as e:
        # No provider response body, tokens or raw secret values on stdout/stderr.
        print("ERROR: " + str(e) if isinstance(e, LabError) else "ERROR: Missing or malformed local lab configuration", file=sys.stderr)
        sys.exit(2)
