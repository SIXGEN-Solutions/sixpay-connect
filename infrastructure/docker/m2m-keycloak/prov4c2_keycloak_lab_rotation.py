#!/usr/bin/env python3
"""SIXPAY PROV-4C.2: disposable loopback Keycloak client-secret-rotation proof.

Only for sixpay-m2m-local / sixpay-partner-test. Mutations require two explicit
flags. Never writes credentials, tokens or HTTP bodies to stdout, disk, or logs.
This is NOT an implementation of the Administration, Vault or production APIs.
"""
from __future__ import annotations

import argparse
import base64
import json
import os
from pathlib import Path
import sys
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode, urlsplit
from urllib.request import ProxyHandler, Request, build_opener

REALM = 'sixpay-m2m-local'
CLIENT_ID = 'sixpay-partner-test'
EXPECTED_CONFIRMATION = f'{REALM}/{CLIENT_ID}'
HERE = Path(__file__).resolve().parent
TIMEOUT_SECONDS = 12


class ProofError(Exception):
    """Sanitized failure. Never includes any response payload or credential."""


def validate_local_origin(raw: str) -> str:
    parsed = urlsplit(raw)
    if (parsed.scheme not in {'http', 'https'}
            or parsed.hostname not in {'localhost', '127.0.0.1', '::1'}
            or parsed.username or parsed.password or parsed.query or parsed.fragment
            or parsed.path not in {'', '/'} or not parsed.port or parsed.port < 1):
        raise ProofError('Only an explicit loopback HTTP(S) origin with port is allowed')
    return raw.rstrip('/')


def read_env(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    if not path.exists():
        return values
    for raw_line in path.read_text(encoding='utf-8').splitlines():
        line = raw_line.strip()
        if not line or line.startswith('#') or '=' not in line:
            continue
        key, value = line.split('=', 1)
        values[key.strip()] = value.strip().strip('"').strip("'")
    return values


def basic_auth(client_id: str, secret: str) -> str:
    return 'Basic ' + base64.b64encode(f'{client_id}:{secret}'.encode()).decode('ascii')


class LabHttp:
    def __init__(self, base_url: str, opener=None):
        self.base = validate_local_origin(base_url)
        self.opener = opener or build_opener(ProxyHandler({}))

    def request(self, method: str, path: str, *, form=None, bearer=None, basic=None):
        if not path.startswith('/') or path.startswith('//'):
            raise ProofError('Invalid local path')
        headers = {'Accept': 'application/json'}
        body = None
        if form is not None:
            body = urlencode(form).encode('utf-8')
            headers['Content-Type'] = 'application/x-www-form-urlencoded'
        if bearer is not None:
            headers['Authorization'] = 'Bearer ' + bearer
        if basic is not None:
            headers['Authorization'] = basic_auth(*basic)
        req = Request(self.base + path, data=body, headers=headers, method=method)
        try:
            with self.opener.open(req, timeout=TIMEOUT_SECONDS) as response:
                raw = response.read(1024 * 1024)
                if not raw:
                    return None
                try:
                    return json.loads(raw)
                except (UnicodeDecodeError, json.JSONDecodeError) as error:
                    raise ProofError(f'Invalid provider response on {method} (redacted)') from None
        except HTTPError as error:
            # NEVER include HTTP response body, URL with credentials, or headers.
            raise ProofError(f'Provider returned HTTP {error.code} on {method}') from None
        except (URLError, OSError, TimeoutError):
            raise ProofError(f'Provider unreachable or outcome uncertain on {method}') from None


def token_accepted(http: LabHttp, secret: str) -> bool:
    path = f'/realms/{REALM}/protocol/openid-connect/token'
    try:
        data = http.request('POST', path,
                            form={'grant_type': 'client_credentials', 'scope': 'payment.initiate'},
                            basic=(CLIENT_ID, secret))
    except ProofError as error:
        if str(error) in {'Provider returned HTTP 400 on POST', 'Provider returned HTTP 401 on POST'}:
            return False
        raise
    return bool(isinstance(data, dict) and data.get('access_token')
                and str(data.get('token_type', '')).lower() == 'bearer')


def admin_token(http: LabHttp, username: str, password: str) -> str:
    # In the disposable start-dev realm only. Never use this grant outside lab.
    response = http.request('POST', '/realms/master/protocol/openid-connect/token', form={
        'grant_type': 'password', 'client_id': 'admin-cli',
        'username': username, 'password': password,
    })
    if not isinstance(response, dict) or not isinstance(response.get('access_token'), str):
        raise ProofError('Admin token was not returned')
    return response['access_token']


def exact_client(http: LabHttp, token: str) -> dict:
    path = f'/admin/realms/{REALM}/clients?clientId={CLIENT_ID}&search=false'
    matches = http.request('GET', path, bearer=token)
    if not isinstance(matches, list):
        raise ProofError('Client lookup malformed')
    exact = [c for c in matches if isinstance(c, dict) and c.get('clientId') == CLIENT_ID]
    if len(exact) != 1:
        raise ProofError('Expected exactly one disposable laboratory client')
    client = exact[0]
    if (not client.get('id') or client.get('enabled') is not True
            or client.get('publicClient') is not False
            or client.get('serviceAccountsEnabled') is not True
            or client.get('fullScopeAllowed') is not False):
        raise ProofError('Laboratory client properties differ from the approved disposable fixture')
    return client


def verify_invariant(before: dict, after: dict) -> None:
    for key in ('id', 'clientId', 'enabled', 'publicClient', 'serviceAccountsEnabled',
                'fullScopeAllowed', 'defaultClientScopes', 'optionalClientScopes'):
        if before.get(key) != after.get(key):
            raise ProofError('Client identity, enabled status or scope assignment changed unexpectedly')


def prove(http: LabHttp, old_secret: str, admin_username: str, admin_password: str,
          *, execute: bool, finalize: bool, confirmation: str) -> list[str]:
    if not old_secret or not admin_username or not admin_password:
        raise ProofError('Missing local-only credentials')
    if execute and confirmation != EXPECTED_CONFIRMATION:
        raise ProofError('Explicit disposable-lab confirmation mismatch')
    if finalize and not execute:
        raise ProofError('Cannot finalize without --execute')

    steps: list[str] = []
    token = admin_token(http, admin_username, admin_password)
    before = exact_client(http, token)
    path = f'/admin/realms/{REALM}/clients/{before["id"]}/client-secret'
    if not token_accepted(http, old_secret):
        raise ProofError('Old local client secret not accepted before rotation')
    steps.append('PASS: disposable client is exact and original secret authenticates')
    if token_accepted(http, old_secret + '-definitely-invalid'):
        raise ProofError('Invalid secret unexpectedly authenticates before rotation')
    steps.append('PASS: invalid credentials are rejected')
    if not execute:
        steps.append('NOT_RUN: rotation mutation requires --execute and --confirm-disposable-lab')
        return steps

    # Exactly one mutative POST. No retries, even after a network timeout/5xx.
    rotated = http.request('POST', path, bearer=token)
    new_secret = rotated.get('value') if isinstance(rotated, dict) else None
    if not isinstance(new_secret, str) or not new_secret or new_secret == old_secret:
        raise ProofError('Rotation response missing distinct secret; manual lab reset required')
    steps.append('PASS: Keycloak returned a distinct new secret (value redacted)')

    # Both must be accepted during the overlap. If this fails, do not DELETE.
    new_ok = token_accepted(http, new_secret)
    old_ok = token_accepted(http, old_secret)
    if not new_ok or not old_ok:
        raise ProofError('Double-validity NOT proven; do not finalize; reset disposable lab')
    steps.append('PASS: old and new secrets both authenticate during overlap')
    after = exact_client(http, token)
    verify_invariant(before, after)
    steps.append('PASS: client configuration and scope assignment unchanged')
    if not finalize:
        steps.append('NOT_RUN: old-secret invalidation requires --finalize')
        steps.append('NOTICE: new secret is not saved; reset the disposable lab after this proof')
        return steps

    # Only after verified overlap, explicitly requested by caller.
    http.request('DELETE', path + '/rotated', bearer=token)
    if token_accepted(http, old_secret):
        raise ProofError('Old secret still authenticates after invalidation')
    if not token_accepted(http, new_secret):
        raise ProofError('New secret not accepted after invalidation')
    steps.append('PASS: old secret rejected and new secret accepted after invalidation')
    steps.append('NOTICE: new secret is intentionally not persisted; reset disposable lab')
    return steps


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description='PROV-4C.2 disposable Keycloak double-validity lab proof')
    parser.add_argument('--base-url', default='http://127.0.0.1:8180')
    parser.add_argument('--execute', action='store_true', help='Perform one mutating rotation in disposable lab')
    parser.add_argument('--finalize', action='store_true', help='Delete rotated old secret after overlap proof')
    parser.add_argument('--confirm-disposable-lab', default='', metavar='REALM/CLIENT')
    args = parser.parse_args(argv)
    try:
        http = LabHttp(args.base_url)
        env = read_env(HERE / '.env')
        old = os.getenv('SIXPAY_M2M_TEST_CLIENT_SECRET') or env.get('SIXPAY_M2M_TEST_CLIENT_SECRET')
        username = os.getenv('KC_BOOTSTRAP_ADMIN_USERNAME') or env.get('KC_BOOTSTRAP_ADMIN_USERNAME')
        password = os.getenv('KC_BOOTSTRAP_ADMIN_PASSWORD') or env.get('KC_BOOTSTRAP_ADMIN_PASSWORD')
        # Credentials are local to the disposable compose fixture only.
        for item in prove(http, old or '', username or '', password or '',
                          execute=args.execute, finalize=args.finalize,
                          confirmation=args.confirm_disposable_lab):
            print(item)
        return 0
    except ProofError as exc:
        print(f'FAIL: {exc}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
