"""Offline contract-free tests for the local Keycloak rotation proof runner."""
import importlib.util
from pathlib import Path
import unittest
from unittest.mock import Mock

PATH = Path(__file__).resolve().parents[1] / 'prov4c2_keycloak_lab_rotation.py'
SPEC = importlib.util.spec_from_file_location('keycloak_lab', PATH)
lab = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(lab)


class FakeLab:
    def __init__(self, *, overlap=True, old_after_delete=False, fail_post=False):
        self.calls = []
        self.overlap = overlap
        self.deleted = False
        self.old_after_delete = old_after_delete
        self.fail_post = fail_post
        self.rotated = False
        self.client = {'id': 'uuid-local', 'clientId': lab.CLIENT_ID, 'enabled': True,
                       'publicClient': False, 'serviceAccountsEnabled': True,
                       'fullScopeAllowed': False, 'optionalClientScopes': ['payment.initiate']}

    def request(self, method, path, *, form=None, bearer=None, basic=None):
        self.calls.append((method, path))
        if path == '/realms/master/protocol/openid-connect/token':
            return {'access_token': 'fake-admin-token'}
        if path.startswith('/admin/realms/') and method == 'GET':
            return [self.client.copy()]
        if path.endswith('/client-secret') and method == 'POST':
            self.rotated = True
            if self.fail_post:
                raise lab.ProofError('Provider unreachable or outcome uncertain on POST')
            return {'value': 'NEW-SECRET'}
        if path.endswith('/client-secret/rotated') and method == 'DELETE':
            self.deleted = True
            return None
        if path.endswith('/protocol/openid-connect/token') and basic is not None:
            secret = basic[1]
            valid = ((secret == 'OLD-SECRET' and (not self.rotated or (self.overlap and (not self.deleted or self.old_after_delete))))
                     or (secret == 'NEW-SECRET' and self.rotated))
            if not valid:
                raise lab.ProofError('Provider returned HTTP 401 on POST')
            return {'access_token': 'fake-access-token', 'token_type': 'Bearer'}
        raise AssertionError((method, path))


class RotationRunnerTests(unittest.TestCase):
    def test_rejects_non_loopback_origins(self):
        for origin in ('https://keycloak.example:8443', 'http://127.0.0.1:8180@evil.example:80',
                       'http://127.0.0.1:8180/admin', 'http://localhost:8180?x=1',
                       'http://localhost', 'file:///etc/passwd'):
            with self.subTest(origin=origin), self.assertRaises(lab.ProofError):
                lab.validate_local_origin(origin)

    def test_dry_run_never_mutates(self):
        fake = FakeLab()
        steps = lab.prove(fake, 'OLD-SECRET', 'admin', 'password', execute=False,
                          finalize=False, confirmation='')
        self.assertTrue(any('NOT_RUN' in s for s in steps))
        self.assertFalse(fake.rotated)

    def test_mutation_requires_explicit_fixture_confirmation(self):
        fake = FakeLab()
        with self.assertRaises(lab.ProofError):
            lab.prove(fake, 'OLD-SECRET', 'admin', 'password', execute=True,
                      finalize=False, confirmation='wrong')
        self.assertEqual(fake.calls, [])

    def test_double_validity_and_invalidation(self):
        fake = FakeLab()
        steps = lab.prove(fake, 'OLD-SECRET', 'admin', 'password', execute=True,
                          finalize=True, confirmation=lab.EXPECTED_CONFIRMATION)
        self.assertTrue(fake.deleted)
        self.assertTrue(any('old secret rejected' in s for s in steps))
        self.assertEqual(sum(1 for method, path in fake.calls if method == 'POST' and path.endswith('/client-secret')), 1)

    def test_failed_overlap_does_not_delete_previous_secret(self):
        fake = FakeLab(overlap=False)
        with self.assertRaisesRegex(lab.ProofError, 'Double-validity NOT proven'):
            lab.prove(fake, 'OLD-SECRET', 'admin', 'password', execute=True,
                      finalize=True, confirmation=lab.EXPECTED_CONFIRMATION)
        self.assertFalse(fake.deleted)

    def test_unknown_mutation_outcome_has_no_retry(self):
        fake = FakeLab(fail_post=True)
        with self.assertRaises(lab.ProofError):
            lab.prove(fake, 'OLD-SECRET', 'admin', 'password', execute=True,
                      finalize=True, confirmation=lab.EXPECTED_CONFIRMATION)
        self.assertEqual(sum(1 for method, path in fake.calls if method == 'POST' and path.endswith('/client-secret')), 1)
        self.assertFalse(fake.deleted)

    def test_cannot_claim_success_if_old_secret_still_works(self):
        fake = FakeLab(old_after_delete=True)
        with self.assertRaisesRegex(lab.ProofError, 'Old secret still authenticates'):
            lab.prove(fake, 'OLD-SECRET', 'admin', 'password', execute=True,
                      finalize=True, confirmation=lab.EXPECTED_CONFIRMATION)

    def test_config_mutation_is_detected(self):
        before = {'id': 'a', 'optionalClientScopes': ['payment.initiate']}
        after = {'id': 'a', 'optionalClientScopes': ['payment.initiate', 'payment.read']}
        with self.assertRaises(lab.ProofError):
            lab.verify_invariant(before, after)


if __name__ == '__main__':
    unittest.main()
