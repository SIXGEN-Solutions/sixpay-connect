#!/usr/bin/env python3
"""PROV-4C.6 - Read-only proof that the Vault current credential authenticates at Keycloak.

Local loopback only. Python stdlib only. Does not create or rotate secrets.
No token or credential is printed or saved.
"""
import argparse
import base64
import json
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

class VerificationError(Exception):
    pass

def env(path):
    if not path.is_file():
        raise VerificationError(f"Required private configuration file missing: {path.name}")
    result = {}
    for raw in path.read_text(encoding="utf-8-sig").splitlines():
        line = raw.strip()
        if line and not line.startswith("#") and "=" in line:
            k,v=line.split("=", 1)
            result[k.strip()] = v.strip().strip('"').strip("'")
    return result

def need(mapping, key):
    value=mapping.get(key)
    if not isinstance(value,str) or not value:
        raise VerificationError("Missing local configuration field: "+key)
    return value

def fetch(method, url, *, payload=None, headers=None, form=False, allow_http=None):
    headers = dict(headers or {})
    data = None
    if payload is not None:
        if form:
            data=urllib.parse.urlencode(payload).encode("utf-8")
            headers["Content-Type"]="application/x-www-form-urlencoded"
        else:
            data=json.dumps(payload).encode("utf-8")
            headers["Content-Type"]="application/json"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(req,timeout=10) as response:
            return response.status,json.load(response)
    except urllib.error.HTTPError as exc:
        if exc.code == allow_http:
            return exc.code,{}
        raise VerificationError(f"Unexpected HTTP {exc.code} from {'Vault' if ':8200/' in url else 'Keycloak'}") from None
    except (urllib.error.URLError,TimeoutError,ConnectionError,OSError,ValueError):
        raise VerificationError("Provider unavailable or unexpected response") from None

def encoded(value):
    return base64.urlsafe_b64encode(value.encode("utf-8")).decode("ascii").rstrip("=")

def main():
    parser=argparse.ArgumentParser(description="Verify a Vault current secret against local Keycloak without revealing it.")
    parser.add_argument("--lab-dir",type=Path,required=True,help="Path to infrastructure/sixpay-vault")
    parser.add_argument("--client-id",default="sixpay-partner-test")
    parser.add_argument("--partner-identifier",default="TRESOR-INS-2026")
    parser.add_argument("--keycloak-url",default="http://127.0.0.1:8180")
    args=parser.parse_args()
    origin=args.keycloak_url.rstrip("/")
    parsed=urllib.parse.urlsplit(origin)
    if parsed.scheme!="http" or parsed.hostname not in ("127.0.0.1","localhost") or parsed.path or parsed.query or parsed.fragment or parsed.username or parsed.password:
        parser.error("--keycloak-url must be a loopback HTTP origin")
    if not args.client_id or not args.partner_identifier or any("/" in x or "\n" in x for x in [args.client_id,args.partner_identifier]):
        parser.error("Invalid client or partner identifier")
    conf=env(args.lab_dir/".env.runtime")
    role=need(conf,"SIXPAY_VAULT_ROLE_ID")
    secret_id=need(conf,"SIXPAY_VAULT_SECRET_ID")
    _,login=fetch("POST","http://127.0.0.1:8200/v1/auth/approle/login",
                 payload={"role_id":role,"secret_id":secret_id})
    token=login.get("auth",{}).get("client_token")
    if not token:
        raise VerificationError("AppRole login did not return a token")
    print("[OK] AppRole authentication")
    path=("secret/data/sixpay/m2m/credentials/"
          +encoded(args.partner_identifier)+"/"+encoded(args.client_id))
    _,resp=fetch("GET","http://127.0.0.1:8200/v1/"+path,
                 headers={"X-Vault-Token":token})
    try:
        doc=resp["data"]["data"]
        current=doc["current_secret"]
        if (doc.get("client_id")!=args.client_id or doc.get("partner_identifier")!=args.partner_identifier
            or not isinstance(current,str) or not current
            or doc.get("pending_secret","") or doc.get("pending_correlation_id","")):
            raise VerificationError("Vault credential document does not match expected clean current state")
    except (KeyError,TypeError):
        raise VerificationError("Vault credential document is missing expected fields") from None
    print("[OK] Vault current credential is present (redacted)")
    auth=base64.b64encode((args.client_id+":"+current).encode("utf-8")).decode("ascii")
    url=origin+"/realms/sixpay-m2m-local/protocol/openid-connect/token"
    status,response=fetch("POST",url,payload={"grant_type":"client_credentials"},
                          form=True,headers={"Authorization":"Basic "+auth},
                          allow_http=401)
    if status!=200 or not response.get("access_token"):
        raise VerificationError("Vault current credential was NOT accepted by Keycloak")
    print("[OK] Vault current credential authenticates at Keycloak")
    invalid=base64.b64encode((args.client_id+":"+current+"-invalid-probe").encode("utf-8")).decode("ascii")
    status,_=fetch("POST",url,payload={"grant_type":"client_credentials"},
                   form=True,headers={"Authorization":"Basic "+invalid},allow_http=401)
    if status!=401:
        raise VerificationError("Invalid credential did not produce HTTP 401")
    print("[OK] Invalid credential rejected by Keycloak")
    print("[PASS] VAULT-3 credential equality proven; no rotation performed; no secret output")

if __name__=="__main__":
    try:
        main()
    except VerificationError as exc:
        print("[FAIL] "+str(exc),file=sys.stderr)
        sys.exit(1)
