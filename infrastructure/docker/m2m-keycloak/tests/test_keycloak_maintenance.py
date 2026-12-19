import argparse
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import keycloak_ops as ops
import keycloak_maintenance as m


def args(**changes):
    values = dict(environment='local', operation='upgrade', env_file='env', backup_dir='backups',
                  native_db_config=None, postgres_container_id='a'*64, container_id='b'*64,
                  deploy=False, final_env_file=None, master_id=None, bootstrap_id=None,
                  bootstrap_user=None, backup_phase='operational', dry_run=True, confirm=None,
                  maintenance_reviewed=False, candidate_image='quay.io/keycloak/keycloak:27.0.0@sha256:'+'c'*64,
                  change_ref='LAB-1', qualification_ref='TEST-1', archive=None, archive_sha256=None,
                  isolated_restore=False, source_pg15_confirmed=False, reset_volume=None,
                  disposable_reset=False, prepare_upgrade=False)
    values.update(changes)
    return argparse.Namespace(**values)


class MaintenanceTests(unittest.TestCase):
    def test_candidate_pin(self):
        self.assertEqual(m.candidate(args().candidate_image), '27.0.0')
        for value in ('latest', 'quay.io/keycloak/keycloak:27.0.0', ops.IMAGE+'@sha256:'+'a'*64):
            with self.assertRaises(ops.Blocked):
                m.candidate(value)

    def test_actual_upgrade_blocked(self):
        with self.assertRaises(ops.Blocked):
            m.validate_args(args(dry_run=False, confirm='project', maintenance_reviewed=True))
        m.validate_args(args(dry_run=False, confirm='project', maintenance_reviewed=True, prepare_upgrade=True))

    def test_remote_and_missing_review_blocked(self):
        for a in (args(environment='production', dry_run=False, confirm='project', prepare_upgrade=True, maintenance_reviewed=True),
                  args(environment='production', operation='reset'), args(dry_run=False, confirm='project', prepare_upgrade=True),
                  args(native_db_config='native')):
            with self.assertRaises(ops.Blocked):
                m.validate_args(a)

    def test_reset_scope(self):
        project = 'sixpay-keycloak-kci07-disposable-test'
        a = args(operation='reset', candidate_image=None, qualification_ref=None,
                 disposable_reset=True, reset_volume=project+'-pgdata')
        m.validate_args(a)
        m.reset_scope({'compose_project': project}, a)
        with self.assertRaises(ops.Blocked):
            m.reset_scope({'compose_project': 'sixpay-keycloak-kci07-lifecycle'}, a)
        with self.assertRaises(ops.Blocked):
            m.validate_args(args(operation='reset', native_db_config='native', postgres_container_id=None))

    def test_rollback_requires_archive(self):
        a = args(operation='rollback', container_id=None, candidate_image=None, qualification_ref=None,
                 archive='backup.dump', archive_sha256='a'*64, isolated_restore=True)
        m.validate_args(a)
        a.isolated_restore = False
        with self.assertRaises(ops.Blocked):
            m.validate_args(a)

    def test_prepare_backup_only(self):
        a = args()
        with patch.object(m, 'checked_model', return_value=(['compose'], {})), \
             patch.object(ops, 'verify_docker'), patch.object(ops, 'verify_http'), \
             patch.object(m.recovery, 'backup') as backup, patch.object(m.life, 'run') as run:
            self.assertEqual(m.prepare_upgrade({}, a, None, None, None), 0)
            self.assertEqual(backup.call_args.args[1].backup_phase, 'pre-upgrade')
            run.assert_not_called()

    def test_reset_running_refused_before_backup(self):
        project = 'sixpay-keycloak-kci07-disposable-test'
        a = args(operation='reset', reset_volume=project+'-pgdata')
        with patch.object(m.life, 'target', return_value=('running', 'healthy')), \
             patch.object(m.install, 'backup') as backup, patch.object(m.life, 'run') as run:
            with self.assertRaises(ops.Blocked):
                m.reset({'compose_project': project}, a, None, None)
            backup.assert_not_called(); run.assert_not_called()

    def test_incomplete_cli_before_config(self):
        for operation in m.OPERATIONS:
            with patch.object(ops, 'load_config') as load:
                self.assertEqual(ops.main([operation, '--environment', 'local', '--config', 'not-used']), 2)
                load.assert_not_called()


if __name__ == '__main__':
    unittest.main()
