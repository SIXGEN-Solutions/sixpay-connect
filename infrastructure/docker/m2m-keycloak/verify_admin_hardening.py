"""Read-only local IAM verification; never print credentials or provider bodies."""
import getpass
import json
import sys
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode, urlsplit, quote
from urllib.request import Request, build_opener, ProxyHandler, HTTPRedirectHandler
import argparse

ROLES = {'manage-clients', 'query-clients', 'view-clients'}
CLIENT = 'sixpay-m2m-admin'
REALM = 'sixpay-m2m-local'

class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def request(url, token=None, form=None):
    headers = {'Accept': 'application/json'}
    if token:
        headers['Authorization'] = 'Bearer ' + token
    data = None
    if form is not None:
        data = urlencode(form).encode('ascii')
        headers['Content-Type'] = 'application/x-www-form-urlencoded'
    opener = build_opener(ProxyHandler({}), NoRedirect())
    try:
        with opener.open(Request(url, data=data, headers=headers), timeout=10) as resp:
            status, raw = resp.status, resp.read(2_000_001)
    except HTTPError as exc:
        status, raw = exc.code, exc.read(2_000_001)
    if len(raw) > 2_000_000:
        raise ValueError('Response exceeds limit')
    try:
        return status, json.loads(raw)
    except (ValueError, UnicodeError):
        return status, None


def verify(base, secret, call=request):
    results = []
    def check(label, condition):
        results.append(bool(condition))
        print(f'{"PASS" if condition else "FAIL"}: {label}')
        return condition
    token_url = f'{base}/realms/{REALM}/protocol/openid-connect/token'
    root = f'{base}/admin/realms/{REALM}'
    form = {'grant_type': 'client_credentials', 'client_id': CLIENT, 'client_secret': secret}
    status, body = call(token_url, form=form)
    token = body.get('access_token') if isinstance(body, dict) else None
    if not check('client_credentials HTTP 200', status == 200 and isinstance(token, str) and bool(token)):
        return False
    status, body = call(root + '/clients?' + urlencode({'clientId': CLIENT, 'exact': 'true'}), token=token)
    if not check('exact client lookup HTTP 200', status == 200 and isinstance(body, list) and len(body) == 1 and isinstance(body[0], dict) and body[0].get('clientId') == CLIENT):
        return False
    client = body[0]
    expected = {'enabled': True, 'publicClient': False, 'standardFlowEnabled': False, 'implicitFlowEnabled': False, 'directAccessGrantsEnabled': False, 'serviceAccountsEnabled': True, 'fullScopeAllowed': False, 'clientAuthenticatorType': 'client-secret', 'protocol': 'openid-connect', 'defaultClientScopes': [], 'optionalClientScopes': [], 'redirectUris': [], 'webOrigins': []}
    for key, value in expected.items():
        check(key, client.get(key) == value and type(client.get(key)) is type(value))
    uuid = client.get('id')
    if not check('provider client identifier present', isinstance(uuid, str) and bool(uuid)):
        return False
    path = root + '/clients/' + quote(uuid, safe='')
    status, mappings = call(path + '/scope-mappings', token=token)
    if check('scope mappings readable', status == 200 and isinstance(mappings, dict)):
        groups = mappings.get('clientMappings') or {}
        mgmt = groups.get('realm-management', {}) if isinstance(groups, dict) else {}
        direct = mgmt.get('mappings', []) if isinstance(mgmt, dict) else []
        names = [r.get('name') for r in direct if isinstance(r, dict)] if isinstance(direct, list) else []
        check('exact direct role scope mappings', isinstance(groups, dict) and set(groups) == {'realm-management'} and not mappings.get('realmMappings') and isinstance(direct, list) and len(direct) == len(names) == 3 and set(names) == ROLES)
        rid = mgmt.get('id') if isinstance(mgmt, dict) else None
        if check('role container identifier present', isinstance(rid, str) and bool(rid)):
            status, effective = call(path + '/scope-mappings/clients/' + quote(rid, safe='') + '/composite', token=token)
            check('effective realm-management scope mappings', status == 200 and isinstance(effective, list) and len(effective) == 3 and all(isinstance(r, dict) for r in effective) and {r.get('name') for r in effective} == ROLES)
    status, mappers = call(path + '/protocol-mappers/models', token=token)
    check('no dedicated protocol mappers', status == 200 and mappers == [])
    status, _ = call(root + '/users?max=1', token=token)
    check('user listing denied HTTP 403', status == 403)
    status, body = call(token_url, form={**form, 'scope': 'offline_access'})
    check('offline_access rejected HTTP 400 invalid_scope', status == 400 and isinstance(body, dict) and body.get('error') == 'invalid_scope')
    return all(results)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-url', default='http://localhost:8180')
    args = parser.parse_args()
    try:
        p = urlsplit(args.base_url)
        if p.scheme not in ('http', 'https') or p.hostname not in ('localhost', '127.0.0.1', '::1') or p.username or p.password or p.query or p.fragment or p.path not in ('', '/') or p.port is None:
            parser.error('explicit loopback origin with port required')
        if not sys.stdin.isatty():
            parser.error('interactive terminal required for secret input')
        secret = getpass.getpass('Current local admin client secret: ')
        if not secret:
            parser.error('secret required')
        return 0 if verify(args.base_url.rstrip('/'), secret) else 1
    except (URLError, OSError, ValueError, TypeError, KeyError, KeyboardInterrupt):
        print('BLOCKED: provider communication or representation error; no body printed.', file=sys.stderr)
        return 2

if __name__ == '__main__':
    sys.exit(main())
