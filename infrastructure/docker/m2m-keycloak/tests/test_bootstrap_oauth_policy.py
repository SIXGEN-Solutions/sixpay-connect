import base64
import json
from pathlib import Path
import sys
import unittest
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
