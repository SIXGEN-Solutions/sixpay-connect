"""KCI-04C: install unassigned Payment scopes for approved initial HTTPS targets."""
import argparse
import getpass
import json
from pathlib import Path
import sys
import time
from urllib.parse import quote
from uuid import UUID

import bootstrap_realm as b

k = b.k
ROOT = b.TARGET
CATALOG = ROOT + '/client-scopes'
NAMES = frozenset(('payment.initiate', 'payment.read', 'payment.confirmation.read',
                   'payment.confirmation.verify', 'payment.confirmation.resend'))
ATTRS = {'include.in.token.scope': 'true', 'display.on.consent.screen': 'false'}


class FreshAPI(k.API):
    """Reuse KCI-03 transport; renew before requests, never replay a failed call."""
    def __init__(self, base, ca, operator, password, readonly=False):
        super().__init__(base, ca, readonly=readonly)
        self.operator = operator
        self._password = password
        self._deadline = 0.0
        self._refreshing = False

    def call(self, path, method='GET', *args, **kwargs):
        # Capture only the existing operator login response, never print tokens.
        if path == '/realms/master/protocol/openid-connect/token' and method == 'POST':
            started = time.monotonic()
            result = super().call(path, method, *args, **kwargs)
            ttl = result.get('expires_in') if isinstance(result, dict) else None
            k.require(type(ttl) is int and ttl > 0, 'Invalid operator token lifetime')
            self._deadline = started + ttl - min(15.0, ttl / 3.0)
            k.require(time.monotonic() < self._deadline, 'Operator token lifetime exhausted during login')
            print('Operator token TTL: ' + str(ttl) + ' s (credentials not displayed)')
            return result
        return super().call(path, method, *args, **kwargs)

    def refresh(self):
        k.require(not self._refreshing, 'Recursive operator renewal blocked')
        self._refreshing = True
        try:
            self._deadline = 0.0
            self.login(self.operator, self._password)
            user = k.exact(self, b.ROOT + '/master/users', 'username', self.operator)
            k.require(user is not None, 'Permanent operator absent')
            k.verify_human(self, user)
            k.require(time.monotonic() < self._deadline, 'Operator verification consumed token lifetime')
        except BaseException:
            self._deadline = 0.0
            self.token = None
            raise
        finally:
            self._refreshing = False

    def ensure_fresh(self):
        if not self._refreshing and time.monotonic() >= self._deadline:
            self.refresh()
        k.require(time.monotonic() < self._deadline, 'Operator token renewal deadline reached')

    def get(self, path):
        self.ensure_fresh()
        return super().get(path)

    def write(self, path, method, body=None, expected=(204,)):
        self.ensure_fresh()
        # A failed or uncertain POST must never be replayed.
        return super().write(path, method, body, expected=expected)


def uid(value):
    k.require(isinstance(value, str) and bool(value), 'Missing provider UUID')
    try:
        k.require(str(UUID(value)) == value, 'Noncanonical provider UUID')
    except ValueError:
        raise k.Blocked('Invalid provider UUID') from None
    return value


def policy():
    root = Path(__file__).resolve().parents[1] / 'realm'
    rows = json.loads((root / 'sixpay-m2m-scope-policy.json').read_text(encoding='utf-8'))
    source = json.loads((root / 'sixpay-m2m-local-realm.json').read_text(encoding='utf-8'))['clientScopes']
    k.require(isinstance(rows, list) and len(rows) == len(NAMES) and
              all(isinstance(r, dict) and set(r) == {'name', 'description', 'protocol', 'attributes'}
                  and isinstance(r['name'], str) and r['name'] in NAMES
                  and isinstance(r['description'], str) and bool(r['description'])
                  and r['protocol'] == 'openid-connect' and r['attributes'] == ATTRS for r in rows),
              'Invalid scope policy')
    by_name = {r['name']: r for r in rows}
    k.require(set(by_name) == NAMES and len(source) == len(NAMES) and
              by_name == {r['name']: r for r in source}, 'Scope policy differs from approved local catalog')
    return by_name


def index(rows, field):
    k.require(isinstance(rows, list), 'Invalid provider list')
    result = {}
    ids = set()
    for row in rows:
        k.require(isinstance(row, dict) and isinstance(row.get(field), str) and bool(row[field]),
                  'Invalid provider identity')
        identifier = uid(row.get('id'))
        k.require(row[field] not in result and identifier not in ids, 'Duplicate provider identity')
        result[row[field]] = row
        ids.add(identifier)
    return result


def associations(api, path, catalog):
    rows = index(api.get(path), 'name')
    result = {name: row['id'] for name, row in rows.items()}
    k.require(all(name in catalog and catalog[name]['id'] == identifier
                  for name, identifier in result.items()), 'Unresolved scope association')
    k.require(not (set(result) & NAMES), 'Payment scope already associated; initial catalog qualification only')
    return result


def clients(api):
    # Small, isolated lab: do not silently truncate or accept duplicate pages.
    rows = []
    for first in range(0, 10000, 100):
        page = api.get(ROOT + '/clients?first=' + str(first) + '&max=100')
        k.require(isinstance(page, list) and len(page) <= 100, 'Invalid client page')
        rows.extend(page)
        index(rows, 'clientId')
        if len(page) < 100:
            return index(rows, 'clientId')
    raise k.Blocked('Client inventory exceeds lab limit')


def verify_scope(api, expected, identifier):
    path = CATALOG + '/' + quote(identifier, safe='')
    row = api.get(path)
    k.require(isinstance(row, dict) and row.get('id') == identifier and
              row.get('name') == expected['name'] and row.get('protocol') == 'openid-connect' and
              isinstance(row.get('attributes'), dict) and
              all(row['attributes'].get(key) == val for key, val in ATTRS.items()),
              'Scope representation drift: ' + expected['name'])
    # Provider may return additional UI metadata; reject unreviewed attributes.
    k.require(set(row['attributes']) <= set(ATTRS), 'Unexpected scope attributes: ' + expected['name'])
    k.require(row.get('protocolMappers') in (None, []), 'Unexpected inline scope mapper')
    k.require(api.get(path + '/protocol-mappers/models') == [], 'Scope protocol mapper present')
    mappings = api.get(path + '/scope-mappings')
    k.require(isinstance(mappings, dict) and set(mappings) <= {'realmMappings', 'clientMappings'} and
              mappings.get('realmMappings') in (None, []) and
              mappings.get('clientMappings') in (None, {}), 'Scope role mappings present or malformed')


def no_business_audience(api, catalog):
    # Check the shared scope catalog, not native Keycloak roles or client flows.
    for name, row in catalog.items():
        path = CATALOG + '/' + quote(row['id'], safe='') + '/protocol-mappers/models'
        mappers = api.get(path)
        k.require(isinstance(mappers, list), 'Invalid mapper inventory')
        for mapper in mappers:
            k.require(isinstance(mapper, dict) and isinstance(mapper.get('name'), str) and
                      isinstance(mapper.get('protocolMapper'), str), 'Invalid mapper representation')
            config = mapper.get('config')
            k.require(isinstance(config, dict), 'Invalid mapper config')
            k.require(mapper['name'] not in ('sixpay-api-audience', 'local-sixpay-api-audience') and
                      config.get('included.custom.audience') != 'sixpay-api' and
                      config.get('included.client.audience') != 'sixpay-api',
                      'Business audience mapper found in shared scope')


def snapshot(api, expected, realm_id, master_id):
    realm_ids = b.inventory(api)
    k.require(realm_ids == {'master': master_id, b.REALM: realm_id}, 'Historical realm identity mismatch')
    b.verify(api, b.policy(), realm_id)
    catalog = index(api.get(CATALOG), 'name')
    for name in sorted(set(catalog) & NAMES):
        verify_scope(api, expected[name], catalog[name]['id'])
    no_business_audience(api, catalog)
    defaults = {kind: associations(api, ROOT + '/' + kind, catalog)
                for kind in ('default-default-client-scopes', 'default-optional-client-scopes')}
    client_state = {}
    for name, client in clients(api).items():
        k.require(type(client.get('enabled')) is bool, 'Missing client enabled state')
        path = ROOT + '/clients/' + quote(client['id'], safe='')
        client_state[name] = (client['id'], client['enabled'],
                              associations(api, path + '/default-client-scopes', catalog),
                              associations(api, path + '/optional-client-scopes', catalog))
    return {'scopes': {name: row['id'] for name, row in catalog.items()},
            'defaults': defaults, 'clients': client_state}


def reconcile(api, mode, expected, realm_id, master_id, refresh=lambda: None):
    k.require(mode in ('dry-run', 'apply', 'verify'), 'Invalid mode')
    before = snapshot(api, expected, realm_id, master_id)
    missing = sorted(NAMES - set(before['scopes']))
    if mode == 'verify':
        k.require(not missing, 'Required scopes absent')
    if mode == 'dry-run':
        for name in missing:
            print('PLAN: create ' + name)
    if mode == 'apply':
        for name in missing:
            # Refresh prior to write; any failure stops, no retry or repair.
            refresh()
            k.require(snapshot(api, expected, realm_id, master_id) == before,
                      'Concurrent configuration change; stop before write')
            api.write(CATALOG, 'POST', expected[name], expected=(201,))
            refresh()
            after = snapshot(api, expected, realm_id, master_id)
            k.require(name in after['scopes'] and set(after['scopes']) == set(before['scopes']) | {name} and
                      all(after['scopes'][n] == identifier for n, identifier in before['scopes'].items()) and
                      after['defaults'] == before['defaults'] and after['clients'] == before['clients'],
                      'Unexpected readback; inspect before any further write')
            print('CREATED: ' + name)
            before = after
    for name in sorted(NAMES & set(before['scopes'])):
        print('PASS: ' + name + ' UUID=' + before['scopes'][name])
    print('PASS: no Payment scope associations; no shared explicit SIXPAY audience mapper')
    print('Administrative mutations: ' + str(len(missing) if mode == 'apply' else 0))
    print('Pending scopes: ' + str(len(missing) if mode == 'dry-run' else 0))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for arg in ('base-url', 'ca-file', 'operator', 'realm-id', 'master-id'):
        parser.add_argument('--' + arg, required=True)
    modes = parser.add_mutually_exclusive_group(required=True)
    for mode in ('dry-run', 'apply', 'verify'):
        modes.add_argument('--' + mode, dest='mode', action='store_const', const=mode)
    k.iam_target.add_arguments(parser)
    args = parser.parse_args()
    try:
        k.iam_target.configure(args, args.mode)
        base = b.target_origin(args.base_url)
        realm_id, master_id = uid(args.realm_id), uid(args.master_id)
        k.require(realm_id != master_id and args.operator == 'sixpay-iam-admin', 'Invalid lab identity')
        expected = policy()
        k.require(sys.stdin.isatty() and Path(args.ca_file).is_file(), 'Interactive terminal and CA file required')
        if args.mode == 'apply':
            k.require(input('Confirm approved target, backup and exclusive window: type INSTALL SCOPES ' + realm_id + ': ') ==
                      'INSTALL SCOPES ' + realm_id, 'Confirmation failed')
        password = getpass.getpass('Permanent IAM administrator password: ')
        k.require(bool(password), 'Password required')
        api = FreshAPI(base, args.ca_file, args.operator, password, readonly=args.mode != 'apply')
        api.refresh()
        reconcile(api, args.mode, expected, realm_id, master_id, api.refresh)
        return 0
    except k.Blocked as exc:
        print('BLOCKED:', exc, file=sys.stderr)
    except (Exception, KeyboardInterrupt):
        print('BLOCKED: communication or representation error; inspect before retry; no credentials printed.', file=sys.stderr)
    return 2


if __name__ == '__main__':
    sys.exit(main())
