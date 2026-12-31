#!/usr/bin/env python3
"""PROV-4C.6 — Reconcile ONE disposable lab Keycloak credential with Vault KV v2.

Only client sixpay-m2m-prov4c6-lab-01 / partner TRESOR-INS-2026. No Git, Docker, Maven,
repository edits, secret files, or Keycloak mutations. Python stdlib only.

--dry-run validates Vault access and the exact clean target document, no writes.
--apply requests the current Keycloak secret in a masked prompt, proves OAuth2
client_credentials validity, and updates the existing Vault document via CAS.
Never prints or persists credentials or bearer tokens.
"""
from __future__ import annotations

import argparse
import base64
import getpass
import json
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

CLIENT = "sixpay-m2m-prov4c6-lab-01"
PARTNER = "TRESOR-INS-2026"
REALM = "sixpay-m2m-local"
VAULT = "http://127.0.0.1:8200"
KEYCLOAK = "http://127.0.0.1:8180"
MAX_RESPONSE_BYTES = 1024 * 1024


class Fail(Exception):
    pass


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())


def env_file(path: Path) -> dict[str, str]:
    if not path.is_file():
        raise Fail("Fichier privé manquant : " + path.name)
    values = {}
    try:
        for line in path.read_text(encoding="utf-8-sig").splitlines():
            item = line.strip()
            if not item or item.startswith("#") or "=" not in item:
                continue
            k, val = item.split("=", 1)
            values[k.strip()] = val.strip().strip('"').strip("'")
    except OSError:
        raise Fail("Impossible de lire " + path.name) from None
    return values


def require(mapping: dict, field: str) -> str:
    result = mapping.get(field)
    if not isinstance(result, str) or not result:
        raise Fail("Configuration manquante : " + field)
    return result


def b64key(value: str) -> str:
    return base64.urlsafe_b64encode(value.encode("utf-8")).decode("ascii").rstrip("=")


PATH = ("/v1/secret/data/sixpay/m2m/credentials/" + b64key(PARTNER) + "/" + b64key(CLIENT))


def request(method: str, url: str, *, headers=None, payload=None, form=False):
    head = {"Accept": "application/json", **(headers or {})}
    data = None
    if payload is not None:
        if form:
            data = urllib.parse.urlencode(payload).encode("utf-8")
            head["Content-Type"] = "application/x-www-form-urlencoded"
        else:
            data = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
            head["Content-Type"] = "application/json"
    req = urllib.request.Request(url, headers=head, data=data, method=method)
    try:
        with HTTP.open(req, timeout=10) as response:
            body = response.read(MAX_RESPONSE_BYTES + 1)
            status = response.status
    except urllib.error.HTTPError as error:
        # Do not read/log HTTP body: could contain a secret or access token.
        error.close()
        return error.code, None
    except (urllib.error.URLError, TimeoutError, ConnectionError, OSError):
        raise Fail("Réponse réseau incertaine : interruption sans nouvelle tentative") from None
    if len(body) > MAX_RESPONSE_BYTES:
        raise Fail("Réponse fournisseur trop volumineuse")
    if not body:
        return status, {}
    try:
        doc = json.loads(body)
    except (ValueError, UnicodeDecodeError):
        raise Fail("Réponse fournisseur JSON invalide") from None
    if not isinstance(doc, dict):
        raise Fail("Réponse fournisseur inattendue")
    return status, doc


def expected(status: int, want: int, description: str):
    if status != want:
        raise Fail(f"{description} : HTTP {status}, attendu {want}")


def approle_token(conf: dict) -> str:
    status, doc = request("POST", VAULT + "/v1/auth/approle/login", payload={
        "role_id": require(conf, "SIXPAY_VAULT_ROLE_ID"),
        "secret_id": require(conf, "SIXPAY_VAULT_SECRET_ID"),
    })
    expected(status, 200, "Authentification Vault AppRole")
    token = doc.get("auth", {}).get("client_token") if isinstance(doc.get("auth"), dict) else None
    if not isinstance(token, str) or not token:
        raise Fail("Vault n'a pas renvoyé de token AppRole")
    return token


def read_state(token: str) -> tuple[int, dict]:
    status, response = request("GET", VAULT + PATH, headers={"X-Vault-Token": token})
    expected(status, 200, "Lecture KV v2 (document déjà préprovisionné requis)")
    try:
        envelope = response["data"]
        data = envelope["data"]
        metadata = envelope["metadata"]
        version = metadata["version"]
    except (KeyError, TypeError):
        raise Fail("Structure KV v2 inattendue") from None
    if not isinstance(version, int) or isinstance(version, bool) or version < 1:
        raise Fail("Version KV v2 invalide")
    if not isinstance(data, dict) or set(data) != {
        "client_id", "partner_identifier", "current_secret", "pending_secret", "pending_correlation_id"
    }:
        raise Fail("Champs KV v2 inattendus : refus d'écraser le document")
    if data["client_id"] != CLIENT or data["partner_identifier"] != PARTNER:
        raise Fail("Association client/partenaire incohérente : arrêt")
    if not isinstance(data["current_secret"], str) or not data["current_secret"]:
        raise Fail("Secret courant Vault absent ou invalide")
    if data["pending_secret"] != "" or data["pending_correlation_id"] != "":
        raise Fail("Rotation en attente détectée : réconciliation interdite")
    return version, data


def keycloak_accepts(value: str) -> bool:
    authorization = base64.b64encode((CLIENT + ":" + value).encode("utf-8")).decode("ascii")
    url = KEYCLOAK + "/realms/" + REALM + "/protocol/openid-connect/token"
    status, response = request("POST", url,
        headers={"Authorization": "Basic " + authorization},
        form=True, payload={"grant_type": "client_credentials"})
    if status in (400, 401):
        return False
    expected(status, 200, "Authentification du secret auprès de Keycloak")
    if not isinstance(response.get("access_token"), str) or not response["access_token"]:
        raise Fail("Keycloak n'a pas émis de token")
    return True


def main() -> int:
    parser = argparse.ArgumentParser(description="Réconciliation contrôlée Keycloak -> Vault (laboratoire uniquement)")
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--dry-run", action="store_true")
    mode.add_argument("--apply", action="store_true")
    parser.add_argument("--lab-dir", type=Path, default=Path.cwd(),
                        help="Répertoire local sixpay-vault contenant .env.runtime")
    args = parser.parse_args()
    conf = env_file(args.lab_dir.resolve() / ".env.runtime")
    token = approle_token(conf)
    print("[OK] AppRole Vault authentifié")
    version, data = read_state(token)
    print(f"[OK] Document KV v2 exact, version={version}, aucun pending")
    # Deliberately no secret input nor mutation during dry run.
    if args.dry_run:
        print("[DRY-RUN] Aucun secret demandé ; aucune écriture ni rotation effectuée")
        return 0
    candidate = getpass.getpass("Secret COURANT Keycloak visible dans Credentials (saisie masquée) : ")
    if not candidate:
        raise Fail("Secret vide : aucune modification")
    if not keycloak_accepts(candidate):
        raise Fail("Secret saisi refusé par Keycloak : Vault inchangé")
    print("[OK] Secret saisi accepté par Keycloak")
    old = data["current_secret"]
    if old == candidate:
        print("[OK] Vault contient déjà ce secret, aucune écriture nécessaire")
        return 0
    if keycloak_accepts(old):
        raise Fail("Ancien secret Vault encore accepté par Keycloak : vérifier une rotation déjà en cours")
    print("[OK] Secret précédent Vault refusé : réconciliation justifiée")
    confirmation = input(f"Tapez exactement 'RECONCILE {CLIENT}' pour mettre à jour KV v2 : ").strip()
    if confirmation != "RECONCILE " + CLIENT:
        raise Fail("Confirmation incorrecte : Vault inchangé")
    # CAS on the version read before user confirmation; no blind replay after error.
    new_data = {
        "client_id": CLIENT,
        "partner_identifier": PARTNER,
        "current_secret": candidate,
        "pending_secret": "",
        "pending_correlation_id": "",
    }
    try:
        status, _ = request("POST", VAULT + PATH,
            headers={"X-Vault-Token": token},
            payload={"options": {"cas": version}, "data": new_data})
    except Fail:
        raise Fail("Résultat d'écriture Vault INCERTAIN : ne pas relancer --apply avant lecture de l'état") from None
    if status != 200:
        raise Fail(f"Ecriture Vault non confirmée (HTTP {status}) : ne pas répéter sans inspection")
    latest_version, latest = read_state(token)
    if latest_version != version + 1 or latest["current_secret"] != candidate:
        raise Fail("Ecriture non confirmée par relecture : enquête manuelle nécessaire")
    if not keycloak_accepts(latest["current_secret"]):
        raise Fail("Nouveau secret Vault refusé lors de la confirmation Keycloak")
    print(f"[PASS] VAULT-3 : secret courant réconcilié (KV v2 version {latest_version}) et accepté par Keycloak")
    print("[INFO] Aucune rotation, aucun changement backend/flag, aucun secret affiché")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (Fail, KeyboardInterrupt, EOFError) as exc:
        message = str(exc) if isinstance(exc, Fail) else "Opération interrompue : aucune nouvelle tentative automatique"
        print("[FAIL] " + message, file=sys.stderr)
        sys.exit(1)
