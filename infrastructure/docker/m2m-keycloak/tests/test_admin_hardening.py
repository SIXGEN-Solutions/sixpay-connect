import contextlib
import io
import unittest
from verify_admin_hardening import verify, ROLES

class TestVerifier(unittest.TestCase):
    def run_case(self, full=False, users=403, extra=False):
        client = dict(clientId='sixpay-m2m-admin', id='test-id', enabled=True, publicClient=False, standardFlowEnabled=False, implicitFlowEnabled=False, directAccessGrantsEnabled=False, serviceAccountsEnabled=True, fullScopeAllowed=full, clientAuthenticatorType='client-secret', protocol='openid-connect', defaultClientScopes=[], optionalClientScopes=[], redirectUris=[], webOrigins=[], secret='do-not-print')
        roles = [{'name': r} for r in ROLES]
        def fake(url, token=None, form=None):
            if form is not None:
                return (400, {'error': 'invalid_scope'}) if 'scope' in form else (200, {'access_token': 'do-not-print'})
            if '/clients?' in url:
                return 200, [client]
            if url.endswith('/scope-mappings'):
                return 200, {'clientMappings': {'realm-management': {'id': 'rm-id', 'mappings': roles + ([{'name': 'extra'}] if extra else [])}}}
            if url.endswith('/composite'):
                return 200, roles
            if url.endswith('/protocol-mappers/models'):
                return 200, []
            if '/users?' in url:
                return users, []
            raise AssertionError('unexpected call')
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            result = verify('http://localhost:8180', 'do-not-print', fake)
        self.assertNotIn('do-not-print', output.getvalue())
        return result
    def test_nominal(self):
        self.assertTrue(self.run_case())
    def test_full_scope(self):
        self.assertFalse(self.run_case(full=True))
    def test_users_allowed(self):
        self.assertFalse(self.run_case(users=200))
    def test_extra_role(self):
        self.assertFalse(self.run_case(extra=True))

if __name__ == '__main__':
    unittest.main()
