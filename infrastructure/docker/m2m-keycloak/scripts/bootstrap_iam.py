"""KCI-04F: orchestrate approved B/C/D/E in an approved initial HTTPS target."""
import argparse
import getpass
import sys
import time
from pathlib import Path
from types import SimpleNamespace
from urllib.parse import quote

import bootstrap_realm as realm
import bootstrap_scopes as scopes
import bootstrap_admin_client as admin
import bootstrap_oauth_policy as oauth

k = admin.k


class CountingAPI(scopes.FreshAPI):
    """Count confirmed Admin REST writes, not token acquisitions. Never retry."""
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.attempted = 0
        self.confirmed = 0
        self.requests = 0
        self.operator_token_requests = 0
        self.http_seconds = 0.0

    def call(self, path, method='GET', *args, **kwargs):
        self.requests += 1
        if path == '/realms/master/protocol/openid-connect/token' and method == 'POST':
            self.operator_token_requests += 1
        started = time.monotonic()
        try:
            return super().call(path, method, *args, **kwargs)
        finally:
            self.http_seconds += time.monotonic() - started

    def write(self, path, method, body=None, expected=(204,)):
        k.require(not self.readonly, 'Administrative write blocked')
        self.ensure_fresh()
        self.attempted += 1
        result = super().write(path, method, body, expected)
        self.confirmed += 1
        return result


def target(args):
    # Preserve B/C approved origin guard as well as D/E identity policy.
    base = realm.target_origin(args.base_url)
    scopes.uid(args.master_id)
    k.require(args.operator == 'sixpay-iam-admin', 'Permanent lab operator required')
    k.require(args.realm == realm.policy()['realm'] and args.client_id == k.CLIENT,
              'Target differs from approved policy')
    k.require(Path(args.ca_file).is_file(), 'CA file required')
    if args.realm_id is not None:
        k.require(admin.target(args) == base, 'Origin mismatch')
    else:
        k.require(args.expect_absent and args.mode != 'verify', 'New realm requires explicit absent expectation')
    return base


def expected_identity(api, args):
    ids = realm.inventory(api)
    k.require(ids.get('master') == args.master_id, 'Master UUID mismatch')
    actual = ids.get(args.realm)
    if args.expect_absent:
        k.require(actual is None, 'Realm exists; supply its independently confirmed UUID instead')
    else:
        k.require(actual is not None and actual == args.realm_id, 'Realm UUID mismatch or missing realm')
    return actual


def preflight(api, args, policy):
    state = scopes.snapshot(api, policy, args.realm_id, args.master_id)
    names = set(state['clients'])
    k.require(names in (oauth.NATIVE, oauth.NATIVE | {args.client_id}),
              'Unexpected clients; initial installation only')
    existing = state['clients'].get(args.client_id)
    k.require(existing is None or existing[1] is True, 'Existing disabled client; no reactivation')
    missing = scopes.NAMES - set(state['scopes'])
    # D/E require a complete catalog. Do not mutate a partial installation with
    # an existing admin whose configuration cannot yet be checked by D.
    k.require(existing is None or not missing, 'Existing admin with incomplete catalog; inspect manually')
    return state, missing, existing


def run(api, args):
    k.require(args.mode in ('dry-run', 'apply', 'verify'), 'Invalid mode')
    k.require(api.readonly == (args.mode != 'apply'), 'Transport mode mismatch')
    policy = scopes.policy()
    rid = expected_identity(api, args)
    print('STAGE KCI-04B', flush=True)
    if rid is None:
        writes_before = api.confirmed
        realm.reconcile(api, args.mode, realm.policy())
        if args.mode == 'dry-run':
            print('PLAN: create five Payment scopes, administrative client and OAuth policy')
            print('DEFERRED: live C/D/E checks require newly created realm')
            return 'PLAN_ONLY'
        k.require(api.confirmed == writes_before + 1, 'Realm appeared concurrently; stop')
        ids = realm.inventory(api)
        k.require(ids.get('master') == args.master_id, 'Master UUID changed')
        rid = scopes.uid(ids.get(args.realm))
        print('Record newly created realm UUID=' + rid)
    else:
        realm.reconcile(api, 'verify', realm.policy())
    current = SimpleNamespace(**{**vars(args), 'realm_id': rid, 'expect_absent': False})
    admin.target(current)
    before, missing, existing = preflight(api, current, policy)
    print('STAGE KCI-04C', flush=True)
    if current.mode == 'verify':
        k.require(not missing and existing is not None, 'Required IAM objects absent')
        print('PASS: Payment scope catalog and associations (validated inventory)', flush=True)
        started = time.monotonic()
        final = oauth.verify_integrated(api, current, before)
        k.require(final == before, 'Final IAM inventory changed')
        result = report_identity(api, current, final, final['clients'][current.client_id])
        print('Complete inventories: 3 (read-only verification path)')
        print('D/E verification duration: {:.2f} s'.format(time.monotonic() - started))
        return result
    scopes.reconcile(api, current.mode, policy, rid, current.master_id, api.refresh)
    if current.mode == 'dry-run' and missing:
        print('PLAN: create administrative client and apply OAuth policy after catalog completion')
        print('DEFERRED: D/E live verification requires complete catalog')
        return 'PLAN_ONLY'
    print('STAGE KCI-04D')
    if existing is None and current.mode == 'dry-run':
        admin.reconcile(api, current)
        print('PLAN: apply OAuth policy after administrative client creation')
        print('DEFERRED: E live verification requires administrative client')
        return 'PLAN_ONLY'
    # E internally runs D verification before any policy write and again after
    # readback. Avoid a third duplicate D verification for an existing client.
    if existing is None:
        admin.reconcile(api, current)
    else:
        print('D verification delegated to existing KCI-04E implementation')
    print('STAGE KCI-04E')
    oauth.reconcile(api, current)
    if current.mode == 'dry-run':
        print('PLAN_ONLY: OAuth live token verification deferred to verify/apply')
        return 'PLAN_ONLY'
    # E verifies B/C/D/E on success; independently record stable object IDs.
    final, missing, existing = preflight(api, current, policy)
    k.require(not missing and existing is not None, 'Final inventory incomplete')
    k.require(all(final['scopes'].get(n) == v for n, v in before['scopes'].items())
              and final['defaults'] == before['defaults']
              and all(final['clients'].get(n) == v for n, v in before['clients'].items()),
              'Existing IAM inventory changed')
    return report_identity(api, current, final, existing)


def report_identity(api, current, final, existing):
    cid = scopes.uid(existing[0])
    service = api.get('/admin/realms/' + current.realm + '/clients/' + quote(cid, safe='') + '/service-account-user')
    sid = scopes.uid(service.get('id'))
    print('Realm UUID=' + current.realm_id)
    for name in sorted(scopes.NAMES):
        print('Scope ' + name + ' UUID=' + final['scopes'][name])
    print('Administrative client UUID=' + cid)
    print('Service account UUID=' + sid)
    print('PASS: integrated B/C/D/E initial IAM policy; partner runtime proof pending')
    return 'VERIFIED'


def parser():
    p = argparse.ArgumentParser(description=__doc__)
    for flag in ('base-url', 'ca-file', 'operator', 'realm', 'master-id', 'client-id'):
        p.add_argument('--' + flag, required=True)
    identity = p.add_mutually_exclusive_group(required=True)
    identity.add_argument('--realm-id')
    identity.add_argument('--expect-absent', action='store_true')
    modes = p.add_mutually_exclusive_group(required=True)
    for mode in ('dry-run', 'apply', 'verify'):
        modes.add_argument('--' + mode, dest='mode', action='store_const', const=mode)
    k.iam_target.add_arguments(p)
    return p


def main():
    args = parser().parse_args()
    api = None
    started = None
    try:
        k.iam_target.configure(args, args.mode)
        base = target(args)
        k.require(sys.stdin.isatty(), 'Interactive terminal required')
        if args.mode == 'apply':
            confirmation = 'INSTALL IAM ' + base + ' ' + args.master_id + ' ' + (args.realm_id or 'ABSENT:' + args.realm) + ' ' + args.client_id
            k.require(input('Confirm approved target, verified backup and exclusive window: type ' + confirmation + ': ') == confirmation,
                      'Confirmation failed')
        password = getpass.getpass('Permanent IAM administrator password: ')
        k.require(bool(password), 'Password required')
        api = CountingAPI(base, args.ca_file, args.operator, password, readonly=args.mode != 'apply')
        started = time.monotonic()
        api.refresh()
        result = run(api, args)
        print('Integrated result: ' + result)
        print('Confirmed administrative mutations: ' + str(api.confirmed))
        return 0
    except k.Blocked as exc:
        print('BLOCKED:', exc, file=sys.stderr)
    except (Exception, KeyboardInterrupt):
        print('BLOCKED: communication or representation error; no credentials printed.', file=sys.stderr)
    finally:
        if api is not None:
            print('HTTP requests attempted: ' + str(api.requests))
            print('Operator token requests: ' + str(api.operator_token_requests))
            print('HTTP call duration: {:.2f} s'.format(api.http_seconds))
            if started is not None:
                print('Total execution duration (excluding user input): {:.2f} s'.format(time.monotonic() - started))
            print('Administrative writes attempted: ' + str(api.attempted))
            print('Administrative writes confirmed: ' + str(api.confirmed))
            if api.attempted != api.confirmed:
                print('UNCERTAIN mutation outcome: inspect before any further write.', file=sys.stderr)
            api.token = None
            api._password = None
    print('STOP: no automatic retry or rollback; inspect partial state before resuming.', file=sys.stderr)
    return 2


if __name__ == '__main__':
    sys.exit(main())
