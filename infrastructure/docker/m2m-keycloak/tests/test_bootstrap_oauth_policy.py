import base64
import json
from pathlib import Path
import sys
import unittest
from types import SimpleNamespace
from unittest.mock import Mock, patch
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'scripts'))
import bootstrap_oauth_policy as policy


def token_body(ttl=60, alg='RS256', refresh=None):
    def enc(value):
        return base64.urlsafe_b64encode(json.dumps(value).encode()).decode().rstrip('=')
    jwt = enc({'alg':alg,'kid':'test'}) + '.' + enc({'iss':'https://test/realms/m2m','azp':'admin','iat':100,'exp':100+ttl}) + '.signature'
    body = {'access_token':jwt,'expires_in':ttl,'refresh_expires_in':0}
    if refresh is not None:
        body['refresh_token'] = refresh
    return body

class OAuthPolicyTests(unittest.TestCase):
    def test_delta_exact(self):
        self.assertEqual(policy.delta(policy.REALM_POLICY, policy.REALM_POLICY), {})
    def test_delta_type(self):
        self.assertEqual(policy.delta({'accessTokenLifespan':'300'}, {'accessTokenLifespan':300}), {'accessTokenLifespan':300})
    def test_nominal(self):
        self.assertTrue(policy.validate_token(token_body(), 'https://test/realms/m2m', 'admin', 60))
    def test_wrong_ttl(self):
        with self.assertRaises(policy.k.Blocked):
            policy.validate_token(token_body(300), 'https://test/realms/m2m', 'admin', 60)
    def test_wrong_algorithm(self):
        with self.assertRaises(policy.k.Blocked):
            policy.validate_token(token_body(alg='HS256'), 'https://test/realms/m2m', 'admin', 60)
    def test_refresh(self):
        with self.assertRaises(policy.k.Blocked):
            policy.validate_token(token_body(refresh='unexpected'), 'https://test/realms/m2m', 'admin', 60)
    def test_wrong_issuer(self):
        with self.assertRaises(policy.k.Blocked):
            policy.validate_token(token_body(), 'https://wrong', 'admin', 60)


class IntegratedOAuthVerificationTests(unittest.TestCase):
    def setUp(self):
        self.api = Mock()
        self.api.readonly = True
        self.api.base = 'https://test'
        self.api.get.return_value = {'value': 'synthetic-test-secret'}
        self.api.call.return_value = (200, token_body())
        self.args = SimpleNamespace(mode='verify', realm='m2m', client_id='admin')
        self.state = {'scopes': {}, 'clients': {}, 'defaults': {}}
        self.rep = (self.state, '/admin/realms/m2m', '/admin/realms/m2m/clients/id',
                    dict(policy.REALM_POLICY), {'attributes': dict(policy.ADMIN_POLICY)})

    def test_reuses_validated_state_and_verifies_admin_once(self):
        with patch.object(policy, 'inspect', return_value=self.rep) as inspect, \
             patch.object(policy.admin, 'reconcile', return_value=self.state) as admin:
            self.assertEqual(self.state, policy.verify_integrated(self.api, self.args, self.state))
            self.assertEqual(2, inspect.call_count)
            admin.assert_called_once_with(self.api, self.args, verified_before=self.state)
            self.api.write.assert_not_called()
            self.api.call.assert_called_once()

    def test_apply_transport_refused(self):
        self.api.readonly = False
        with self.assertRaises(policy.k.Blocked):
            policy.verify_integrated(self.api, self.args, self.state)
        self.api.get.assert_not_called()

    def test_policy_drift_stops_before_admin(self):
        invalid = (*self.rep[:3], {}, self.rep[4])
        with patch.object(policy, 'inspect', return_value=invalid), \
             patch.object(policy.admin, 'reconcile') as admin:
            with self.assertRaises(policy.k.Blocked):
                policy.verify_integrated(self.api, self.args, self.state)
            admin.assert_not_called()
            self.api.write.assert_not_called()

    def test_secret_drift_refused(self):
        self.api.get.side_effect = [{'value': 'before'}, {'value': 'after'}]
        with patch.object(policy, 'inspect', return_value=self.rep), \
             patch.object(policy.admin, 'reconcile', return_value=self.state):
            with self.assertRaises(policy.k.Blocked):
                policy.verify_integrated(self.api, self.args, self.state)
            self.api.call.assert_not_called()

    def test_wrong_token_ttl_refused(self):
        self.api.call.return_value = (200, token_body(300))
        with patch.object(policy, 'inspect', return_value=self.rep), \
             patch.object(policy.admin, 'reconcile', return_value=self.state):
            with self.assertRaises(policy.k.Blocked):
                policy.verify_integrated(self.api, self.args, self.state)
            self.api.write.assert_not_called()
