"""Offline wiring tests against the existing IAM bootstrap entry points."""
from pathlib import Path
import subprocess
import sys
import unittest
from unittest.mock import Mock, patch

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'scripts'))
sys.path.insert(0, str(ROOT))
import iam_target as target
import bootstrap_keycloak as k
import bootstrap_realm as realm

BASE = 'https://iam-lab.example.invalid:8643'
ISSUER = 'https://iam-lab.example.invalid'
MASTER = '556cd380-0e51-4607-b51c-7c302f8170b5'


class BootstrapTargetWiringTests(unittest.TestCase):
    def setUp(self):
        self.addCleanup(setattr, target, '_active', target._active)
        target._active = target.Policy('local', BASE, ISSUER, None, frozenset(), MASTER)

    def api(self, *responses):
        api = object.__new__(k.API)
        api.base = BASE
        api.token = None
        api._target_checked = False
        api.call = Mock(side_effect=responses)
        return api

    def test_master_discovery_rejects_wrong_issuer_before_login(self):
        api = self.api({'issuer': BASE + '/realms/master'})
        with self.assertRaises(k.Blocked):
            api.login('operator', 'synthetic-test-only')
        api.call.assert_called_once_with('/realms/master/.well-known/openid-configuration')
        self.assertIsNone(api.token)

    def test_login_checks_canonical_issuer_and_master_uuid(self):
        api = self.api({'issuer': ISSUER + '/realms/master'},
                       {'access_token': 'synthetic-test-token'},
                       {'systemInfo': {'version': '26.8.1'}},
                       {'realm': 'master', 'id': MASTER})
        self.assertIs(api.login('operator', 'synthetic-test-only'), api)
        self.assertEqual([c.args[0] for c in api.call.call_args_list], [
            '/realms/master/.well-known/openid-configuration',
            '/realms/master/protocol/openid-connect/token',
            '/admin/serverinfo', '/admin/realms/master'])

    def test_wrong_master_uuid_blocks_login(self):
        api = self.api({'issuer': ISSUER + '/realms/master'},
                       {'access_token': 'synthetic-test-token'},
                       {'systemInfo': {'version': '26.8.1'}},
                       {'realm': 'master', 'id': 'different'})
        with self.assertRaises(k.Blocked):
            api.login('operator', 'synthetic-test-only')
        self.assertEqual(api.call.call_count, 4)

    def test_explicit_realm_guard_uses_selected_origin(self):
        self.assertEqual(realm.target_origin(BASE), BASE)
        with self.assertRaises(k.Blocked):
            realm.target_origin('https://localhost:8543')

    def test_legacy_realm_guard_remains_fixed(self):
        target._active = None
        self.assertEqual(realm.target_origin('https://localhost:8543'), 'https://localhost:8543')
        with self.assertRaises(k.Blocked):
            realm.target_origin('https://localhost:8643')

    def test_readonly_cannot_disguise_mutation_as_token_call(self):
        target._active = None
        api = k.API('http://localhost:8181', readonly=True)
        api.opener = Mock()
        for method, path in (
                ('DELETE', '/realms/master/protocol/openid-connect/token'),
                ('PUT', '/realms/master/protocol/openid-connect/token'),
                ('POST', '/admin/realms/master/protocol/openid-connect/token')):
            with self.subTest(method=method, path=path), self.assertRaises(k.Blocked):
                api.call(path, method, form={'test': 'synthetic'})
        api.opener.open.assert_not_called()

    def test_cli_help_exposes_common_options(self):
        for path in (
                'scripts/bootstrap_keycloak.py', 'scripts/bootstrap_realm.py',
                'scripts/bootstrap_scopes.py', 'scripts/bootstrap_admin_client.py',
                'scripts/bootstrap_oauth_policy.py', 'scripts/bootstrap_iam.py',
                'verify_admin_hardening.py'):
            with self.subTest(path=path):
                result = subprocess.run([sys.executable, str(ROOT / path), '--help'],
                                        cwd=ROOT, capture_output=True, text=True, timeout=15)
                self.assertEqual(result.returncode, 0, result.stderr)
                for option in ('--environment', '--issuer-origin', '--allowed-address', '--approval-ref'):
                    self.assertIn(option, result.stdout)


if __name__ == '__main__':
    unittest.main()
