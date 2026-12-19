"""KCI08 controlled initialization resume regression tests."""

import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

import keycloak_ops as ops
import keycloak_installation as installation


class ResumeIdentityTests(unittest.TestCase):

    BOOTSTRAP = "00000000-0000-4000-8000-000000000001"
    PERMANENT = "00000000-0000-4000-8000-000000000002"
    OTHER = "00000000-0000-4000-8000-000000000003"

    def permanent(self):
        return {
            "id": self.PERMANENT,
            "username": installation.PERMANENT,
        }

    def test_fresh_initialization(self):
        installation.validate_resume_identity(
            None, None, self.BOOTSTRAP
        )

    def test_existing_admin_requires_explicit_resume(self):
        with self.assertRaises(ops.Blocked):
            installation.validate_resume_identity(
                self.permanent(), None, self.BOOTSTRAP
            )

    def test_resume_matching_identity(self):
        installation.validate_resume_identity(
            self.permanent(), self.PERMANENT,
            self.BOOTSTRAP
        )

    def test_resume_missing_identity(self):
        with self.assertRaises(ops.Blocked):
            installation.validate_resume_identity(
                None, self.PERMANENT, self.BOOTSTRAP
            )

    def test_resume_wrong_uuid(self):
        with self.assertRaises(ops.Blocked):
            installation.validate_resume_identity(
                self.permanent(), self.OTHER,
                self.BOOTSTRAP
            )

    def test_resume_cannot_adopt_bootstrap(self):
        with self.assertRaises(ops.Blocked):
            installation.validate_resume_identity(
                self.permanent(), self.BOOTSTRAP,
                self.BOOTSTRAP
            )

    def test_resume_wrong_username(self):
        user = self.permanent()
        user["username"] = "unexpected-admin"
        with self.assertRaises(ops.Blocked):
            installation.validate_resume_identity(
                user, self.PERMANENT, self.BOOTSTRAP
            )


if __name__ == "__main__":
    unittest.main()
