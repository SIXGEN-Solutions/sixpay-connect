"""KCI-04B: explicit initial realm initialization for approved HTTPS targets."""
import argparse
import getpass
import json
from pathlib import Path
import sys

import bootstrap_keycloak as k

BASE = 'https://localhost:8543'
REALM = 'sixpay-m2m'
ROOT = '/admin/realms'
TARGET = ROOT + '/' + REALM
EXPECTED = {'realm': REALM, 'enabled': True, 'registrationAllowed': False, 'sslRequired': 'all'}


def policy():
    value = json.loads((Path(__file__).resolve().parents[1] / 'realm' / 'sixpay-m2m-realm-policy.json').read_text(encoding='utf-8'))
    k.require(isinstance(value, dict) and value.keys() == EXPECTED.keys() and all(type(value[x]) is type(v) and value[x] == v for x, v in EXPECTED.items()), 'Policy mismatch')
    return value


def target_origin(value):
    base = k.origin(value)
    if k.iam_target.explicit():
        k.require(base.startswith('https://'), 'HTTPS required')
        return base
    k.require(base == BASE, 'Only isolated HTTPS lab localhost:8543 is allowed in legacy mode')
    return BASE


def inventory(api):
    rows = api.get(ROOT)
    k.require(isinstance(rows, list) and all(isinstance(r, dict) and isinstance(r.get('realm'), str) and isinstance(r.get('id'), str) and r['id'] for r in rows), 'Invalid realm inventory')
    names = [r['realm'] for r in rows]
    k.require(len(names) == len(set(names)) and len({r['id'] for r in rows}) == len(rows) and set(names) in ({'master'}, {'master', REALM}), 'Unexpected or ambiguous realm inventory; stop')
    return {r['realm']: r['id'] for r in rows}


def verify(api, expected, identifier):
    realm = api.get(TARGET)
    k.require(isinstance(realm, dict) and realm.get('id') == identifier and all(type(realm.get(key)) is type(val) and realm[key] == val for key, val in expected.items()), 'Realm policy or identity mismatch; no repair')
    # Exact lookup for the forbidden demonstration fixture; never read secrets.
    fixture = k.exact(api, TARGET + '/clients', 'clientId', 'sixpay-partner-test')
    k.require(fixture is None, 'Demonstration fixture present; no repair')
    print('PASS: KCI-04B realm policy; UUID=' + identifier)


def reconcile(api, mode, expected):
    before = inventory(api)
    if REALM in before:
        verify(api, expected, before[REALM])
        print('UNCHANGED: existing realm; no administrative mutation')
        return
    k.require(mode != 'verify', 'Required realm absent')
    if mode == 'dry-run':
        print('PLAN: create sixpay-m2m; no administrative mutation')
        return
    k.require(mode == 'apply', 'Invalid mode')
    # Single POST; never retry or repair on an uncertain result.
    api.write(ROOT, 'POST', expected, expected=(201,))
    after = inventory(api)
    k.require(REALM in after and after['master'] == before['master'], 'Unexpected inventory after creation; inspect before retry')
    verify(api, expected, after[REALM])
    print('CREATED: sixpay-m2m')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-url', required=True)
    parser.add_argument('--ca-file', required=True)
    parser.add_argument('--operator', required=True)
    modes = parser.add_mutually_exclusive_group(required=True)
    for mode in ('dry-run', 'apply', 'verify'):
        modes.add_argument('--' + mode, dest='mode', action='store_const', const=mode)
    k.iam_target.add_arguments(parser)
    args = parser.parse_args()
    try:
        k.iam_target.configure(args, args.mode)
        base = target_origin(args.base_url)
        expected = policy()
        k.require(sys.stdin.isatty() and Path(args.ca_file).is_file(), 'Interactive terminal and CA file required')
        k.require(args.operator == 'sixpay-iam-admin', 'Permanent lab operator required')
        if args.mode == 'apply':
            k.require(input('Confirm approved target, backup and exclusive operator window by typing ' + base + ' ' + REALM + ': ') == base + ' ' + REALM, 'Confirmation failed')
        password = getpass.getpass('Permanent IAM administrator password: ')
        k.require(bool(password), 'Password required')
        api = k.API(base, args.ca_file, readonly=args.mode != 'apply').login(args.operator, password)
        user = k.exact(api, ROOT + '/master/users', 'username', args.operator)
        k.require(user is not None, 'Permanent operator absent')
        k.verify_human(api, user)
        reconcile(api, args.mode, expected)
        return 0
    except k.Blocked as exc:
        print('BLOCKED:', exc, file=sys.stderr)
    except (Exception, KeyboardInterrupt):
        print('BLOCKED: communication or representation error; inspect state before retry. No credentials printed.', file=sys.stderr)
    return 2


if __name__ == '__main__':
    sys.exit(main())
