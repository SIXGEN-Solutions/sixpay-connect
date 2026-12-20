"""KCI-04D offline checks (no provider communication)."""
import sys
from pathlib import Path
from types import SimpleNamespace
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'scripts'))
import bootstrap_admin_client as d

class AdminClientTests(unittest.TestCase):
    def args(self, mode='apply'):
        return SimpleNamespace(realm='sixpay-m2m', client_id='sixpay-m2m-admin', realm_id='r', master_id='m', mode=mode)

    def state(self):
        return {'scopes': dict.fromkeys(d.scopes.NAMES,'id'), 'defaults': {}, 'clients': {}}

    def test_disabled_existing_never_mutated(self):
        api = Mock()
        with patch.object(d.scopes,'policy'), patch.object(d.scopes,'snapshot',return_value=self.state()), patch.object(d.k,'exact',return_value={'enabled':False}), patch.object(d.k,'technical') as technical:
            with self.assertRaises(d.k.Blocked):
                d.reconcile(api,self.args())
            technical.assert_not_called()
            api.write.assert_not_called()

    def test_dry_run_absent_no_mutation(self):
        api = Mock()
        with patch.object(d.scopes,'policy'), patch.object(d.scopes,'snapshot',return_value=self.state()), patch.object(d.k,'exact',return_value=None), patch.object(d.k,'technical') as technical:
            d.reconcile(api,self.args('dry-run'))
            technical.assert_not_called()
            api.write.assert_not_called()

    def test_verify_absent_refused(self):
        api = Mock()
        with patch.object(d.scopes,'policy'), patch.object(d.scopes,'snapshot',return_value=self.state()), patch.object(d.k,'exact',return_value=None):
            with self.assertRaises(d.k.Blocked):
                d.reconcile(api,self.args('verify'))
            api.write.assert_not_called()

    def test_missing_catalog_refused(self):
        api = Mock()
        with patch.object(d.scopes,'policy'), patch.object(d.scopes,'snapshot',return_value={'scopes':{}}):
            with self.assertRaises(d.k.Blocked):
                d.reconcile(api,self.args())
            api.write.assert_not_called()

    def test_realm_validation(self):
        for value in ('master','a/b','', '.. /'):
            with self.assertRaises(d.k.Blocked):
                d.k.validate_realm(value)
        self.assertEqual(d.k.validate_realm('sixpay-m2m'),'sixpay-m2m')

    def test_duplicate_roles_refused(self):
        with self.assertRaises(d.k.Blocked):
            d.role_names([{'name':'x','id':'1'},{'name':'x','id':'2'}])

    def test_remote_rejected(self):
        with self.assertRaises(d.k.Blocked):
            d.target(SimpleNamespace(base_url='https://example.invalid:8543'))

if __name__ == '__main__':
    unittest.main()
