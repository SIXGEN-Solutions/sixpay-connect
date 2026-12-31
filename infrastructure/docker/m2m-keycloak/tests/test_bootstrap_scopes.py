"""Offline KCI-04C tests; no provider connection."""
import sys
from pathlib import Path
import unittest
from unittest.mock import Mock, patch
from uuid import UUID

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'scripts'))
import bootstrap_scopes as s


def uid(n):
    return str(UUID(int=n))


class ScopeTests(unittest.TestCase):
    def setUp(self):
        self.api = Mock()
        self.expected = s.policy()
        self.names = sorted(s.NAMES)
        self.full = {name: uid(i+10) for i, name in enumerate(self.names)}
        self.blank = {'scopes': {}, 'defaults': {}, 'clients': {'revoked': (uid(100), False, {}, {})}}

    def state(self, scopes):
        return dict(self.blank, scopes=scopes)

    def run_mode(self, mode):
        s.reconcile(self.api, mode, self.expected, uid(1), uid(2))

    def test_policy(self):
        self.assertEqual(set(self.expected), s.NAMES)

    def test_dry_run_no_write(self):
        with patch.object(s, 'snapshot', return_value=self.blank):
            self.run_mode('dry-run')
        self.api.write.assert_not_called()

    def test_verify_missing(self):
        with patch.object(s, 'snapshot', return_value=self.blank), self.assertRaises(s.k.Blocked):
            self.run_mode('verify')
        self.api.write.assert_not_called()

    def test_idempotence(self):
        with patch.object(s, 'snapshot', return_value=self.state(self.full)):
            self.run_mode('apply')
        self.api.write.assert_not_called()

    def test_create_five(self):
        states = [self.blank]
        current = {}
        for name in self.names:
            states.append(self.state(dict(current)))
            current[name] = self.full[name]
            states.append(self.state(dict(current)))
        with patch.object(s, 'snapshot', side_effect=states):
            self.run_mode('apply')
        self.assertEqual(self.api.write.call_count, 5)
        for call, name in zip(self.api.write.call_args_list, self.names):
            self.assertEqual(call.args, (s.CATALOG, 'POST', self.expected[name]))
            self.assertEqual(call.kwargs, {'expected': (201,)})

    def test_partial_catalog_only_missing_created(self):
        partial = dict(self.full)
        missing = self.names[-1]
        del partial[missing]
        with patch.object(s, 'snapshot', side_effect=[self.state(partial), self.state(partial), self.state(self.full)]):
            self.run_mode('apply')
        self.api.write.assert_called_once_with(s.CATALOG, 'POST', self.expected[missing], expected=(201,))

    def test_no_retry_uncertain(self):
        self.api.write.side_effect = TimeoutError()
        with patch.object(s, 'snapshot', return_value=self.blank), self.assertRaises(TimeoutError):
            self.run_mode('apply')
        self.assertEqual(self.api.write.call_count, 1)

    def test_concurrent_drift(self):
        with patch.object(s, 'snapshot', side_effect=[self.blank, self.state(self.full)]), self.assertRaises(s.k.Blocked):
            self.run_mode('apply')
        self.api.write.assert_not_called()

    def test_readback_revoked_client_changed(self):
        changed = self.state({self.names[0]: self.full[self.names[0]]})
        changed['clients'] = {'revoked': (uid(100), True, {}, {})}
        with patch.object(s, 'snapshot', side_effect=[self.blank, self.blank, changed]), self.assertRaises(s.k.Blocked):
            self.run_mode('apply')
        self.assertEqual(self.api.write.call_count, 1)

    def test_duplicate_scope(self):
        for rows in ([{'name':'a','id':uid(1)},{'name':'a','id':uid(2)}],
                     [{'name':'a','id':uid(1)},{'name':'b','id':uid(1)}]):
            with self.assertRaises(s.k.Blocked):
                s.index(rows, 'name')

    def test_scope_drift(self):
        name = self.names[0]
        row = dict(self.expected[name], id=self.full[name])
        for replies in ([dict(row, protocol='saml')], [row, [{'name':'unexpected'}]],
                        [row, [], {'realmMappings':[{'name':'unexpected'}]}], [row, [], None]):
            self.api.get.side_effect = replies
            with self.assertRaises(s.k.Blocked):
                s.verify_scope(self.api, self.expected[name], self.full[name])

    def test_valid_scope(self):
        name = self.names[0]
        self.api.get.side_effect = [dict(self.expected[name], id=self.full[name]), [], {}]
        s.verify_scope(self.api, self.expected[name], self.full[name])

    def test_global_or_client_association(self):
        name = self.names[0]
        row = {'name':name,'id':self.full[name]}
        self.api.get.return_value = [row]
        with self.assertRaises(s.k.Blocked):
            s.associations(self.api, '/test', {name:row})

    def test_shared_audience(self):
        self.api.get.return_value = [{'name':'other','protocolMapper':'oidc-audience-mapper',
                                     'config':{'included.custom.audience':'sixpay-api'}}]
        with self.assertRaises(s.k.Blocked):
            s.no_business_audience(self.api, {'roles':{'id':uid(1)}})

    def test_wrong_realm_id(self):
        with patch.object(s.b, 'inventory', return_value={'master':uid(2),s.b.REALM:uid(3)}), self.assertRaises(s.k.Blocked):
            s.snapshot(self.api, self.expected, uid(1), uid(2))
        self.api.write.assert_not_called()


class TokenRenewalTests(unittest.TestCase):
    def setUp(self):
        self.api = s.FreshAPI(s.b.BASE, None, 'sixpay-iam-admin', 'test-only')

    def test_token_deadline_uses_expires_in(self):
        with patch.object(s.k.API, 'call', return_value={'expires_in': 60}), patch.object(s.time, 'monotonic', return_value=100):
            self.api.call('/realms/master/protocol/openid-connect/token', 'POST')
        self.assertEqual(self.api._deadline, 145)

    def test_invalid_lifetime_fails_closed(self):
        for value in (None, 0, -1, True, '60'):
            with self.subTest(value=value), patch.object(s.k.API, 'call', return_value={'expires_in': value}), self.assertRaises(s.k.Blocked):
                self.api.call('/realms/master/protocol/openid-connect/token', 'POST')

    def test_get_renews_during_inventory(self):
        self.api._deadline = 45
        def renew():
            self.api._deadline = 100
        with patch.object(s.time, 'monotonic', return_value=46), patch.object(self.api, 'refresh', side_effect=renew) as refresh, patch.object(s.k.API, 'get', return_value=[]) as get:
            self.api.get('/inventory')
            self.api.get('/next')
        refresh.assert_called_once()
        self.assertEqual(get.call_count, 2)

    def test_failed_renewal_blocks_request(self):
        with patch.object(self.api, 'refresh', side_effect=s.k.Blocked('denied')), patch.object(s.k.API, 'get') as get, self.assertRaises(s.k.Blocked):
            self.api.get('/inventory')
        get.assert_not_called()

    def test_get_401_not_replayed(self):
        self.api._deadline = 100
        with patch.object(s.time, 'monotonic', return_value=10), patch.object(s.k.API, 'get', side_effect=s.k.Blocked('HTTP 401')) as get, self.assertRaises(s.k.Blocked):
            self.api.get('/inventory')
        get.assert_called_once()

    def test_write_failure_not_replayed(self):
        self.api._deadline = 100
        with patch.object(s.time, 'monotonic', return_value=10), patch.object(s.k.API, 'write', side_effect=TimeoutError()) as write, self.assertRaises(TimeoutError):
            self.api.write(s.CATALOG, 'POST', {})
        write.assert_called_once()

    def test_refresh_checks_operator(self):
        def login(*args):
            self.api._deadline = 100
        with patch.object(s.time, 'monotonic', return_value=10), patch.object(self.api, 'login', side_effect=login), patch.object(s.k, 'exact', return_value={'id': 'operator'}), patch.object(s.k, 'verify_human') as verify:
            self.api.refresh()
        verify.assert_called_once_with(self.api, {'id': 'operator'})


if __name__ == '__main__':
    unittest.main()
