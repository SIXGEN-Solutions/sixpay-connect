"""KCI-04D: install or verify the dedicated technical administrator in an approved initial HTTPS environment."""
import argparse
import getpass
import json
import base64
from pathlib import Path
import secrets
import sys
from types import SimpleNamespace
from urllib.parse import quote, urlencode, urlsplit

import bootstrap_scopes as scopes
import bootstrap_realm as realm_bootstrap
import bootstrap_keycloak as k


def target(args):
    base = k.origin(args.base_url)
    k.require(urlsplit(base).scheme == 'https', 'HTTPS required')
    k.require(Path(args.ca_file).is_file(), 'CA file required')
    name = k.validate_realm(args.realm)
    k.require(name == realm_bootstrap.policy()['realm'], 'Realm differs from approved KCI-04B policy')
    k.require(args.client_id == k.CLIENT, 'Client differs from approved administrative identity')
    scopes.uid(args.realm_id)
    scopes.uid(args.master_id)
    k.require(args.realm_id != args.master_id, 'Realm identifiers must differ')
    return base


def role_names(rows):
    k.require(isinstance(rows, list) and all(isinstance(r, dict) and isinstance(r.get('name'), str) and r.get('id') for r in rows), 'Invalid role representation')
    names = {r['name'] for r in rows}
    k.require(len(names) == len(rows), 'Duplicate role')
    return names


def check_service(api, root, path, service, mg, created):
    sp = root + '/users/' + quote(scopes.uid(service.get('id')), safe='')
    user = api.get(sp)
    k.require(user.get('id') == service['id'] and user.get('enabled') is True, 'Service account unavailable')
    k.require(api.get(sp + '/groups?first=0&max=1') == [], 'Service account group membership not allowed')
    direct = role_names(api.get(sp + '/role-mappings/realm'))
    # Keycloak may assign its native default realm role to new service accounts.
    default = api.get(root).get('defaultRole')
    k.require(isinstance(default, dict) and isinstance(default.get('name'), str), 'Missing native default realm role')
    k.require(direct <= {default['name']}, 'Unexpected direct realm role')
    effective = role_names(api.get(sp + '/role-mappings/realm/composite'))
    native = role_names(api.get(root + '/roles/' + quote(default['name'], safe='') + '/composites'))
    # Native default realm roles may include offline_access and uma_authorization.
    # They must not become effective token grants: scope mappings are separately checked by KCI-03.
    k.require(effective <= native | {default['name']}, 'Unexpected inherited realm role')
    for client in scopes.clients(api).values():
        cid = scopes.uid(client['id'])
        roles = role_names(api.get(sp + '/role-mappings/clients/' + quote(cid, safe='') + '/composite'))
        if cid == mg:
            k.require(roles == k.ROLES, 'Unexpected effective administrative roles')
        elif client['clientId'] == 'account':
            # Only native default account roles; no effective business/admin role allowed.
            k.require(roles <= {'view-profile', 'manage-account', 'manage-account-links'}, 'Unexpected account roles')
        else:
            k.require(not roles, 'Unexpected effective role in another client')
    print('PASS: service account inheritance checked; UUID=' + service['id'])


def claims(token):
    # Decode for inspection only; token comes directly from verified TLS.
    parts = token.split('.')
    k.require(len(parts) == 3, 'Unexpected access token format')
    payload = parts[1] + '=' * (-len(parts[1]) % 4)
    result = json.loads(base64.urlsafe_b64decode(payload))
    k.require(isinstance(result, dict), 'Invalid token claims')
    return result


def check_token(api, args, root, client, secret):
    token_path = '/realms/' + args.realm + '/protocol/openid-connect/token'
    form = {'grant_type': 'client_credentials', 'client_id': args.client_id, 'client_secret': secret}
    def issue(extra):
        return api.call(token_path, 'POST', form={**form, **extra}, raw_status=True)
    def validate(body):
        k.require(isinstance(body, dict) and isinstance(body.get('access_token'), str), 'Missing technical token')
        token = body['access_token']
        c = claims(token)
        k.require(c.get('iss') == k.iam_target.issuer_for(api.base, args.realm) and c.get('azp') == args.client_id, 'Unexpected technical token identity')
        aud = c.get('aud', [])
        k.require(isinstance(aud, (str, list)) and 'sixpay-api' not in ([aud] if isinstance(aud,str) else aud), 'Payment audience present')
        scope = c.get('scope', '')
        k.require(isinstance(scope,str) and not (set(scope.split()) & (scopes.NAMES | {'offline_access'})), 'Unexpected business/offline scope')
        return token
    status, body = issue({})
    k.require(status == 200, 'Technical token refused')
    token = validate(body)
    status, rows = api.call(root + '/client-scopes', token=token, raw_status=True)
    k.require(status == 200 and scopes.NAMES <= set(scopes.index(rows, 'name')), 'Technical account lacks catalog visibility')
    status, body = issue({})
    k.require(status == 200, 'Technical token refused')
    status, _ = api.call('/admin/realms/master/clients?max=1', token=validate(body), raw_status=True)
    k.require(status == 403, 'Expected master realm access denial')
    status, _ = issue({'client_secret': secrets.token_urlsafe(32)})
    k.require(status == 401, 'Invalid secret not rejected as expected')
    for name in sorted(scopes.NAMES):
        status, body = issue({'scope': name})
        if status == 200:
            validate(body)
        else:
            k.require(status == 400 and isinstance(body, dict) and body.get('error') == 'invalid_scope', 'Unexpected Payment scope response')
    print('PASS: technical token scope/audience, catalog visibility, wrong secret and master denial')


def reconcile(api, args, *, verified_before=None):
    root = '/admin/realms/' + args.realm
    expected = scopes.policy()
    if verified_before is not None:
        k.require(api.readonly and args.mode == 'verify', 'Snapshot reuse restricted to read-only verification')
    before = (scopes.snapshot(api, expected, args.realm_id, args.master_id)
              if verified_before is None else verified_before)
    k.require(scopes.NAMES <= set(before['scopes']), 'Payment catalog incomplete')
    client = k.exact(api, root + '/clients', 'clientId', args.client_id)
    k.require(client is None or client.get('enabled') is True, 'Existing disabled client; no reactivation')
    if client is None and args.mode == 'dry-run':
        print('PLAN: create disabled technical client, configure and verify before activation; no mutation')
        return
    k.require(client is not None or args.mode == 'apply', 'Technical client absent')
    secret_before = None
    if client is not None:
        path = root + '/clients/' + quote(scopes.uid(client['id']), safe='')
        secret_before = api.get(path + '/client-secret').get('value')
        k.require(isinstance(secret_before, str) and secret_before, 'Existing credential unavailable')
    def pre(api, path, service, mg, created):
        check_service(api, root, path, service, mg, created)
        # Ensure realm and scope identity have not changed during setup.
        current = scopes.snapshot(api, expected, args.realm_id, args.master_id)
        old_clients = {n:v for n,v in current['clients'].items() if n != args.client_id}
        expected_clients = {n:v for n,v in before['clients'].items() if n != args.client_id}
        k.require(current['scopes'] == before['scopes'] and current['defaults'] == before['defaults'] and old_clients == expected_clients, 'Concurrent IAM drift')
    k.technical(api, SimpleNamespace(apply=args.mode == 'apply'), realm_name=args.realm, client_id=args.client_id, before_enable=pre)
    current = k.exact(api, root + '/clients', 'clientId', args.client_id)
    k.require(current is not None and current.get('enabled') is True, 'Technical client unavailable after bootstrap')
    cid = scopes.uid(current['id'])
    k.require(client is None or cid == client['id'], 'Existing client identity changed')
    path = root + '/clients/' + quote(cid, safe='')
    secret = api.get(path + '/client-secret').get('value')
    k.require(isinstance(secret,str) and secret and (secret_before is None or secrets.compare_digest(secret_before,secret)), 'Existing secret changed')
    check_token(api, args, root, current, secret)
    after = scopes.snapshot(api, expected, args.realm_id, args.master_id)
    k.require(after['scopes'] == before['scopes'] and after['defaults'] == before['defaults'] and {n:v for n,v in after['clients'].items() if n != args.client_id} == {n:v for n,v in before['clients'].items() if n != args.client_id}, 'Unexpected IAM drift')
    print('PASS: technical client UUID=' + cid)
    print('CREATED' if client is None else 'UNCHANGED: no administrative mutation')
    return after


def main():
    p = argparse.ArgumentParser(description=__doc__)
    for flag in ('base-url','ca-file','operator','realm','realm-id','master-id','client-id'):
        p.add_argument('--'+flag, required=True)
    modes = p.add_mutually_exclusive_group(required=True)
    for mode in ('dry-run','apply','verify'):
        modes.add_argument('--'+mode, dest='mode', action='store_const', const=mode)
    k.iam_target.add_arguments(p)
    args = p.parse_args()
    try:
        k.iam_target.configure(args, args.mode)
        base = target(args)
        k.require(sys.stdin.isatty(), 'Interactive terminal required')
        if args.mode == 'apply':
            confirmation = 'INSTALL ADMIN ' + base + ' ' + args.realm_id + ' ' + args.client_id
            k.require(input('Confirm approved target, backup and exclusive window: type '+confirmation+': ') == confirmation, 'Confirmation failed')
        password = getpass.getpass('Permanent IAM administrator password: ')
        k.require(bool(password), 'Password required')
        api = scopes.FreshAPI(base,args.ca_file,args.operator,password,readonly=args.mode != 'apply')
        api.refresh()
        reconcile(api,args)
        return 0
    except k.Blocked as exc:
        print('BLOCKED:',exc,file=sys.stderr)
    except (Exception,KeyboardInterrupt):
        print('BLOCKED: communication or representation error; inspect state before retry. No credentials printed.',file=sys.stderr)
    return 2

if __name__ == '__main__':
    sys.exit(main())
