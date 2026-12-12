"""Offline KCI-04B tests; no provider connection."""
import sys
from pathlib import Path
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'scripts'))
import bootstrap_realm as b


class RealmTests(unittest.TestCase):
    def setUp(self):
        self.api = Mock()
        self.expected = b.policy()
        self.master = {'realm': 'master', 'id': 'master-id'}
        self.realm = dict(self.expected, id='realm-id')

    def test_policy(self):
        self.assertEqual(self.expected, b.EXPECTED)

    def test_target(self):
        for url in ('http://localhost:8543', 'https://localhost:8182', 'https://example.org:8543'):
            with self.assertRaises(b.k.Blocked):
                b.target_origin(url)

    def test_dry_run(self):
        self.api.get.return_value = [self.master]
        b.reconcile(self.api, 'dry-run', self.expected)
        self.api.write.assert_not_called()

    def test_missing_verify(self):
        self.api.get.return_value = [self.master]
        with self.assertRaises(b.k.Blocked):
            b.reconcile(self.api, 'verify', self.expected)
        self.api.write.assert_not_called()

    def test_create(self):
        self.api.get.side_effect = [[self.master], [self.master, self.realm], self.realm, []]
        b.reconcile(self.api, 'apply', self.expected)
        self.api.write.assert_called_once_with(b.ROOT, 'POST', self.expected, expected=(201,))

    def test_existing(self):
        self.api.get.side_effect = [[self.master, self.realm], self.realm, []]
        b.reconcile(self.api, 'apply', self.expected)
        self.api.write.assert_not_called()

    def test_drift(self):
        for change in ({'enabled': False}, {'sslRequired': 'none'}, {'registrationAllowed': True}, {'id': 'different'}):
            api = Mock()
            api.get.side_effect = [[self.master, self.realm], dict(self.realm, **change)]
            with self.assertRaises(b.k.Blocked):
                b.reconcile(api, 'apply', self.expected)
            api.write.assert_not_called()

    def test_fixture(self):
        self.api.get.side_effect = [[self.master, self.realm], self.realm, [{'clientId': 'sixpay-partner-test', 'id': 'fixture'}]]
        with self.assertRaises(b.k.Blocked):
            b.reconcile(self.api, 'apply', self.expected)
        self.api.write.assert_not_called()

    def test_unexpected_inventory(self):
        self.api.get.return_value = [self.master, {'realm': 'sixpay-m2m-local', 'id': 'local'}]
        with self.assertRaises(b.k.Blocked):
            b.reconcile(self.api, 'apply', self.expected)
        self.api.write.assert_not_called()

    def test_uncertain_write(self):
        self.api.get.return_value = [self.master]
        self.api.write.side_effect = TimeoutError()
        with self.assertRaises(TimeoutError):
            b.reconcile(self.api, 'apply', self.expected)
        self.assertEqual(self.api.write.call_count, 1)
        self.assertEqual(self.api.get.call_count, 1)


if __name__ == '__main__':
    unittest.main()
