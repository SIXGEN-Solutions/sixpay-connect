#!/usr/bin/env python3
"""PROV-4C.6 read-only Keycloak client eligibility preflight.
Only disposable sixpay-m2m-local realm on 127.0.0.1:8180.
Does NOT modify clients, secrets, realm, Vault or SIXPAY.
"""
from __future__ import annotations
import argparse
import json
import sys
from pathlib import Path
from urllib.parse import urlencode, quote
from urllib.request import Request, build_opener, ProxyHandler
from urllib.error import HTTPError, URLError

class LabError(Exception):
    pass

def load_env(path):
    if not path.is_file():
        raise LabError("Keycloak .env not found")
    result={}
    for raw in path.read_text(encoding="utf-8-sig").splitlines():
        s=raw.strip()
        if s and not s.startswith("#") and "=" in s:
            k,v=s.split("=",1)
            result[k.strip()]=v.strip().strip('"').strip("'")
    return result

def request(url, *, form=None, bearer=None):
    headers={"Accept":"application/json"}
    body=None
    if form is not None:
        body=urlencode(form).encode("utf-8")
        headers["Content-Type"]="application/x-www-form-urlencoded"
    if bearer:
        headers["Authorization"]="Bearer "+bearer
    opener=build_opener(ProxyHandler({}))
    try:
        with opener.open(Request(url,data=body,headers=headers,
                                method="POST" if body is not None else "GET"),timeout=10) as resp:
            return json.load(resp)
    except HTTPError as ex:
        raise LabError("Keycloak API rejected request with HTTP "+str(ex.code)) from None
    except (URLError, OSError, ValueError):
        raise LabError("Keycloak unavailable or response invalid") from None

def main():
    a=argparse.ArgumentParser(description="Read-only Keycloak PROV-4C.6 eligibility preflight")
    a.add_argument("--keycloak-dir",type=Path,required=True)
    a.add_argument("--client-id",default="sixpay-partner-test")
    a.add_argument("--base-url",default="http://127.0.0.1:8180")
    args=a.parse_args()
    if args.base_url!="http://127.0.0.1:8180":
        a.error("Only the approved local laboratory origin http://127.0.0.1:8180 is supported")
    if not args.client_id or not args.client_id.replace(".","").replace("_","").replace("-","").isalnum():
        a.error("Invalid client identifier")
    env=load_env(args.keycloak_dir/".env")
    username=env.get("KC_BOOTSTRAP_ADMIN_USERNAME")
    password=env.get("KC_BOOTSTRAP_ADMIN_PASSWORD")
    if not username or not password:
        raise LabError("Missing Keycloak local admin credentials in ignored .env")
    base=args.base_url
    response=request(base+"/realms/master/protocol/openid-connect/token",
                     form={"grant_type":"password","client_id":"admin-cli",
                           "username":username,"password":password})
    token=response.get("access_token")
    if not isinstance(token,str) or not token:
        raise LabError("No Keycloak admin token")
    cid=quote(args.client_id,safe="")
    clients=request(base+"/admin/realms/sixpay-m2m-local/clients?clientId="+cid+"&search=false",
                    bearer=token)
    if not isinstance(clients,list):
        raise LabError("Unexpected Keycloak lookup result")
    exact=[x for x in clients if isinstance(x,dict) and x.get("clientId")==args.client_id]
    if len(exact)!=1 or not isinstance(exact[0].get("id"),str):
        raise LabError("Expected one exact Keycloak client")
    client=request(base+"/admin/realms/sixpay-m2m-local/clients/"+quote(exact[0]["id"],safe=""),bearer=token)
    if not isinstance(client,dict):
        raise LabError("Unexpected Keycloak client document")
    tests={
        "enabled":client.get("enabled") is True,
        "SIXPAY ownership marker":isinstance(client.get("attributes"),dict) and client["attributes"].get("sixpay.prov2.managed")=="true",
        "fullScopeAllowed=false":client.get("fullScopeAllowed") is False,
        "defaultClientScopes empty":client.get("defaultClientScopes")==[],
        "optionalClientScopes empty":client.get("optionalClientScopes")==[],
        "serviceAccountsEnabled=true":client.get("serviceAccountsEnabled") is True,
        "publicClient=false":client.get("publicClient") is False
    }
    for label,value in tests.items():
        print(("[OK] " if value else "[BLOCKED] ")+label)
    print("[INFO] No Keycloak secret, token, client payload or credential was printed")
    print("[INFO] Partner active status, Security association, revocation and PostgreSQL operation state not tested")
    if all(tests.values()):
        print("[PASS] Keycloak-side eligibility criteria observed; SIXPAY-side checks still required")
        return 0
    print("[BLOCKED] This Keycloak client is not eligible for SIXPAY managed rotation; do not invoke rotation")
    return 2

if __name__=="__main__":
    try:
        sys.exit(main())
    except LabError as ex:
        print("[FAIL] "+str(ex),file=sys.stderr)
        sys.exit(1)
