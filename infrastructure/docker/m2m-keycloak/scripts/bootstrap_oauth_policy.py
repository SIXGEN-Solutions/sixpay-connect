"""KCI-04E: apply approved OAuth policy to an approved initial KCI-04D target."""
import argparse
import getpass
import json
import base64
import secrets
import sys
from urllib.parse import quote
import bootstrap_admin_client as admin

k = admin.k
scopes = admin.scopes
REALM_POLICY = {'accessTokenLifespan': 300, 'defaultSignatureAlgorithm': 'RS256'}
ADMIN_POLICY = {'access.token.lifespan': '60', 'client_credentials.use_refresh_token': 'false', 'access.token.signed.response.alg': 'RS256'}
NATIVE = {'account', 'account-console', 'admin-cli', 'broker', 'realm-management', 'security-admin-console'}


def delta(current, desired):
    k.require(isinstance(current, dict), 'Invalid representation')
    return {key: value for key, value in desired.items()
            if type(current.get(key)) is not type(value) or current.get(key) != value}


def validate_token(body, issuer, client_id, ttl):
    k.require(isinstance(body, dict) and type(body.get('expires_in')) is int and body['expires_in'] == ttl, 'Unexpected token TTL')
    k.require(not body.get('refresh_token') and body.get('refresh_expires_in', 0) == 0, 'Unexpected refresh token')
    token = body.get('access_token')
    k.require(isinstance(token, str) and bool(token), 'Missing access token')
    header = token.split('.')[0]
    header = json.loads(base64.urlsafe_b64decode(header + '=' * (-len(header) % 4)))
    claims = admin.claims(token)
    k.require(header.get('alg') == 'RS256' and isinstance(header.get('kid'), str) and bool(header['kid']), 'Unexpected signature header')
    k.require(claims.get('iss') == issuer and claims.get('azp') == client_id, 'Token identity mismatch')
    k.require(type(claims.get('iat')) is int and type(claims.get('exp')) is int and claims['exp'] - claims['iat'] == ttl, 'Unexpected JWT lifetime')
    return token


def inspect(api, args, *, verified_state=None):
    state = (scopes.snapshot(api, scopes.policy(), args.realm_id, args.master_id)
             if verified_state is None else verified_state)
    k.require(scopes.NAMES <= set(state['scopes']), 'Payment catalog incomplete')
    k.require(set(state['clients']) == NATIVE | {args.client_id}, 'Initial dedicated realm only; unexpected clients')
    root = '/admin/realms/' + args.realm
    client = k.exact(api, root + '/clients', 'clientId', args.client_id)
    k.require(client is not None and client.get('enabled') is True, 'Administrative client missing or disabled')
    cid = scopes.uid(client['id'])
    path = root + '/clients/' + quote(cid, safe='')
    realm = api.get(root)
    full = api.get(path)
    k.require(realm.get('id') == args.realm_id and full.get('id') == cid and full.get('clientId') == args.client_id and full.get('enabled') is True, 'Identity mismatch')
    attrs = full.get('attributes')
    k.require(isinstance(attrs, dict), 'Missing client attributes')
    return state, root, path, realm, full


def verify_integrated(api, args, before):
    """Read-only KCI-04F path: reuse validated inventory; preserve all D/E checks."""
    k.require(api.readonly and args.mode == 'verify', 'Integrated verification requires read-only mode')
    _, root, path, realm, client = inspect(api, args, verified_state=before)
    k.require(not delta(realm, REALM_POLICY) and not delta(client['attributes'], ADMIN_POLICY), 'OAuth policy drift')
    secret = api.get(path + '/client-secret').get('value')
    k.require(isinstance(secret, str) and bool(secret), 'Missing administrative credential')
    # D still performs its intermediate inventory, role checks, token negatives and final inventory.
    print('STAGE KCI-04D: full administrative verification', flush=True)
    after = admin.reconcile(api, args, verified_before=before)
    k.require(after == before, 'IAM inventory changed during verification')
    print('STAGE KCI-04E: OAuth readback and token verification', flush=True)
    _, _, final_path, final_realm, final_client = inspect(api, args, verified_state=after)
    k.require(final_path == path and not delta(final_realm, REALM_POLICY)
              and not delta(final_client['attributes'], ADMIN_POLICY), 'OAuth policy or identity drift')
    k.require(final_client['attributes'] == client['attributes'], 'Client attributes changed during verification')
    k.require(secrets.compare_digest(secret, api.get(path + '/client-secret').get('value', '')), 'Administrative credential changed')
    issuer = k.iam_target.issuer_for(api.base, args.realm)
    status, body = api.call('/realms/' + args.realm + '/protocol/openid-connect/token', 'POST', form={'grant_type':'client_credentials','client_id':args.client_id,'client_secret':secret}, raw_status=True)
    k.require(status == 200, 'Administrative token refused')
    validate_token(body, issuer, args.client_id, 60)
    print('PASS: administrative TTL 60 s; RS256 header; no refresh token')
    print('PASS: realm TTL 300 s configured; partner token proof pending KCI-05')
    return after


def reconcile(api, args):
    # Reuse KCI-04D verification before touching policy (never creates a client).
    from types import SimpleNamespace
    admin.reconcile(api, SimpleNamespace(**{**vars(args), 'mode': 'verify'}))
    before, root, path, realm, client = inspect(api, args)
    rd = delta(realm, REALM_POLICY)
    cd = delta(client['attributes'], ADMIN_POLICY)
    print('Realm policy pending: ' + ', '.join(sorted(rd)))
    print('Admin policy pending: ' + ', '.join(sorted(cd)))
    if args.mode == 'dry-run':
        print('Administrative mutations: 0')
        return
    k.require(args.mode == 'apply' or not (rd or cd), 'OAuth policy drift')
    count = 0
    if rd or cd:
        # Exclusive operator window required; no automatic replay or rollback.
        check = inspect(api, args)
        k.require(check[0] == before and check[3] == realm and check[4] == client, 'Concurrent drift before mutation')
    secret = api.get(path + '/client-secret').get('value')
    k.require(isinstance(secret, str) and bool(secret), 'Missing administrative credential')
    if rd:
        api.write(root, 'PUT', rd)
        count += 1
        k.require(not delta(api.get(root), REALM_POLICY), 'Realm policy readback failed')
    if cd:
        current = api.get(path)
        k.require(current == client, 'Concurrent client drift; stop')
        api.write(path, 'PUT', {'attributes': {**client['attributes'], **ADMIN_POLICY}})
        count += 1
    after, _, _, new_realm, new_client = inspect(api, args)
    k.require(after == before and not delta(new_realm, REALM_POLICY) and not delta(new_client['attributes'], ADMIN_POLICY), 'Policy or inventory readback failed')
    k.require({x:y for x,y in new_client['attributes'].items() if x not in ADMIN_POLICY} == {x:y for x,y in client['attributes'].items() if x not in ADMIN_POLICY}, 'Unrelated client attributes changed')
    k.require(secrets.compare_digest(secret, api.get(path + '/client-secret').get('value', '')), 'Administrative credential changed')
    issuer = k.iam_target.issuer_for(api.base, args.realm)
    status, body = api.call('/realms/' + args.realm + '/protocol/openid-connect/token', 'POST', form={'grant_type':'client_credentials','client_id':args.client_id,'client_secret':secret}, raw_status=True)
    k.require(status == 200, 'Administrative token refused')
    validate_token(body, issuer, args.client_id, 60)
    admin.reconcile(api, SimpleNamespace(**{**vars(args), 'mode': 'verify'}))
    print('PASS: administrative TTL 60 s; RS256 header; no refresh token')
    print('PASS: realm TTL 300 s configured; partner token proof pending KCI-05')
    print('Administrative mutations: ' + str(count))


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
        base = admin.target(args)
        k.require(sys.stdin.isatty(), 'Interactive terminal required')
        if args.mode == 'apply':
            confirm = 'INSTALL OAUTH ' + base + ' ' + args.realm_id + ' ' + args.client_id
            k.require(input('Confirm approved target, backup and exclusive window: type '+confirm+': ') == confirm, 'Confirmation failed')
        password = getpass.getpass('Permanent IAM administrator password: ')
        k.require(bool(password), 'Password required')
        api = scopes.FreshAPI(base,args.ca_file,args.operator,password,readonly=args.mode != 'apply')
        api.refresh()
        reconcile(api,args)
        return 0
    except k.Blocked as exc:
        print('BLOCKED:',exc,file=sys.stderr)
    except (Exception,KeyboardInterrupt):
        print('BLOCKED: provider or representation error; inspect state before retry. No credentials printed.',file=sys.stderr)
    return 2

if __name__ == '__main__':
    sys.exit(main())
