import sys
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'scripts'))
import bootstrap_iam as iam

RID = 'c18fac55-3496-4631-8cf6-d2e32c50ad12'
MID = '556cd380-0e51-4607-b51c-7c302f8170b5'
CID = '00000000-0000-4000-8000-000000000001'
SID = '00000000-0000-4000-8000-000000000002'


def args(mode='verify', absent=False):
    return SimpleNamespace(mode=mode, realm='sixpay-m2m', client_id=iam.k.CLIENT,
                           realm_id=None if absent else RID, master_id=MID, expect_absent=absent)


def state(admin=True, missing=False):
    clients = {n: (n, True, {}, {}) for n in iam.oauth.NATIVE}
    if admin:
        clients[iam.k.CLIENT] = (CID, True, {}, {})
    names = set(iam.scopes.NAMES)
    if missing:
        names.pop()
    return {'clients': clients, 'scopes': {n:n for n in names}, 'defaults': {}}


class BootstrapIamTest(unittest.TestCase):
    def setUp(self):
        self.api = Mock()
        self.api.readonly = True
        self.api.confirmed = 0
        self.api.get.return_value = {'id': SID}
        self.api.refresh = Mock()

    def test_master_mismatch(self):
        with patch.object(iam.realm, 'inventory', return_value={'master': RID}):
            with self.assertRaises(iam.k.Blocked):
                iam.expected_identity(self.api, args())

    def test_absent_not_authorized(self):
        with patch.object(iam.realm, 'inventory', return_value={'master': MID}):
            with self.assertRaises(iam.k.Blocked):
                iam.expected_identity(self.api, args())

    def test_absent_expectation_refuses_existing(self):
        with patch.object(iam.realm, 'inventory', return_value={'master': MID, 'sixpay-m2m': RID}):
            with self.assertRaises(iam.k.Blocked):
                iam.expected_identity(self.api, args('apply', True))

    def test_wrong_realm_id(self):
        with patch.object(iam.realm, 'inventory', return_value={'master': MID, 'sixpay-m2m': MID}):
            with self.assertRaises(iam.k.Blocked):
                iam.expected_identity(self.api, args())

    def test_disabled_admin_refused(self):
        s = state()
        s['clients'][iam.k.CLIENT] = (CID, False, {}, {})
        with patch.object(iam.scopes, 'snapshot', return_value=s):
            with self.assertRaises(iam.k.Blocked):
                iam.preflight(self.api, args(), {})

    def test_unexpected_client_refused(self):
        s = state()
        s['clients']['unexpected'] = (CID, True, {}, {})
        with patch.object(iam.scopes, 'snapshot', return_value=s):
            with self.assertRaises(iam.k.Blocked):
                iam.preflight(self.api, args(), {})

    def test_partial_catalog_existing_admin_refused(self):
        with patch.object(iam.scopes, 'snapshot', return_value=state(missing=True)):
            with self.assertRaises(iam.k.Blocked):
                iam.preflight(self.api, args(), {})

    def test_absent_dry_run_defers_dependent_steps(self):
        with patch.object(iam.realm, 'inventory', return_value={'master': MID}), \
             patch.object(iam.realm, 'reconcile') as b, \
             patch.object(iam.scopes, 'reconcile') as c, \
             patch.object(iam.oauth, 'reconcile') as e:
            self.assertEqual('PLAN_ONLY', iam.run(self.api, args('dry-run', True)))
            b.assert_called_once()
            c.assert_not_called()
            e.assert_not_called()
            self.api.write.assert_not_called()

    def test_existing_verify_reuses_oauth_verifier(self):
        s = state()
        with patch.object(iam.realm, 'inventory', return_value={'master': MID, 'sixpay-m2m': RID}), \
             patch.object(iam.realm, 'reconcile'), patch.object(iam.admin, 'target'), \
             patch.object(iam.scopes, 'snapshot', return_value=s), \
             patch.object(iam.scopes, 'reconcile') as c, \
             patch.object(iam.admin, 'reconcile') as d, \
             patch.object(iam.oauth, 'verify_integrated', return_value=s) as e:
            self.assertEqual('VERIFIED', iam.run(self.api, args()))
            c.assert_not_called()  # C was already checked by preflight.
            d.assert_not_called()  # E owns D verification for existing client.
            e.assert_called_once()
            self.assertEqual(s, e.call_args.args[2])
            self.api.write.assert_not_called()

    def test_failure_stops_later_stages(self):
        with patch.object(iam.realm, 'inventory', return_value={'master': MID, 'sixpay-m2m': RID}), \
             patch.object(iam.realm, 'reconcile'), patch.object(iam.admin, 'target'), \
             patch.object(iam.scopes, 'snapshot', return_value=state(False)), \
             patch.object(iam.scopes, 'reconcile', side_effect=iam.k.Blocked('failure')), \
             patch.object(iam.admin, 'reconcile') as d, patch.object(iam.oauth, 'reconcile') as e:
            with self.assertRaises(iam.k.Blocked):
                iam.run(self.api, args('dry-run'))
            d.assert_not_called()
            e.assert_not_called()

    def test_verify_missing_admin_stops_before_oauth(self):
        with patch.object(iam.realm, 'inventory', return_value={'master': MID, 'sixpay-m2m': RID}), \
             patch.object(iam.realm, 'reconcile'), patch.object(iam.admin, 'target'), \
             patch.object(iam.scopes, 'snapshot', return_value=state(False)), \
             patch.object(iam.oauth, 'verify_integrated') as e:
            with self.assertRaises(iam.k.Blocked):
                iam.run(self.api, args())
            e.assert_not_called()
            self.api.write.assert_not_called()

    def test_verify_final_inventory_drift_stops(self):
        with patch.object(iam.realm, 'inventory', return_value={'master': MID, 'sixpay-m2m': RID}), \
             patch.object(iam.realm, 'reconcile'), patch.object(iam.admin, 'target'), \
             patch.object(iam.scopes, 'snapshot', return_value=state()), \
             patch.object(iam.oauth, 'verify_integrated', return_value=state(False)):
            with self.assertRaises(iam.k.Blocked):
                iam.run(self.api, args())
            self.api.write.assert_not_called()

    def test_transport_mode_mismatch(self):
        with self.assertRaises(iam.k.Blocked):
            iam.run(self.api, args('apply'))

    def test_counting_readonly_blocks_write(self):
        api = object.__new__(iam.CountingAPI)
        api.readonly = True
        api.attempted = api.confirmed = 0
        with self.assertRaises(iam.k.Blocked):
            api.write('/admin/realms', 'POST', {})
        self.assertEqual((0, 0), (api.attempted, api.confirmed))

    def test_counting_uncertain_write_no_retry(self):
        api = object.__new__(iam.CountingAPI)
        api.readonly = False
        api.attempted = api.confirmed = 0
        with patch.object(api, 'ensure_fresh'), patch.object(iam.scopes.FreshAPI, 'write', side_effect=iam.k.Blocked('uncertain')) as write:
            with self.assertRaises(iam.k.Blocked):
                api.write('/admin/realms', 'POST', {})
            write.assert_called_once()
        self.assertEqual((1, 0), (api.attempted, api.confirmed))


if __name__ == '__main__':
    unittest.main()
