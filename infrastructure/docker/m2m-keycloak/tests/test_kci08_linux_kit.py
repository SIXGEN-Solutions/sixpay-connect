"""F04 kit tests: no Docker, live service or production data."""
import contextlib
import io
import json
from pathlib import Path
import stat
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch
from contextlib import nullcontext

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import keycloak_backup_job as job
import keycloak_linux_permissions as perms
import keycloak_ops as ops
import keycloak_lifecycle as life

KC = 'a' * 64
PG = 'b' * 64


class LinuxKitTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        self.job_file = self.root / 'job.json'
        self.cfg_file = self.root / 'ops.json'
        self.ca = self.root / 'ca.pem'
        self.env = self.root / 'final.env'
        self.backups = self.root / 'backups'
        self.backups.mkdir()
        self.ca.write_text('synthetic trust material')
        self.env.write_text('synthetic fixture')
        self.cfg_file.write_text('synthetic config')
        self.cfg = dict(environment='staging', compose_project='sixpay-keycloak-staging',
                        direct_origin='https://direct.example.invalid:8443',
                        issuer_origin='https://issuer.example.invalid', docker_context='default',
                        allowed_addresses=['10.0.0.20'], approval_ref='CHG-TEST', ca_file=str(self.ca))
        self.spec = dict(environment='staging', ops_config=str(self.cfg_file), env_file=str(self.env),
                         backup_dir=str(self.backups), container_id=KC, postgres_container_id=PG,
                         native_db_config=None, approval_ref='CHG-TEST', reviewed_plan_sha256=None)
        self.write()
        # File ownership and OS lock semantics have separate tests; orchestration
        # tests use immutable synthetic paths and run identically on Windows.
        for obj, attr, kw in ((job, 'restricted_file', {'side_effect': Path}),
                              (job, 'trusted_ca', {'side_effect': Path}),
                              (job.ind, 'protected_dir', {'side_effect': Path}),
                              (ops, 'load_config', {'return_value': self.cfg}),
                              (job.sys, 'platform', {'new': 'linux'})):
            patcher = patch.object(obj, attr, **kw)
            patcher.start()
            self.addCleanup(patcher.stop)

    def write(self):
        self.job_file.write_text(json.dumps(self.spec), encoding='utf-8')

    def approve(self):
        digest = job.plan(str(self.job_file))[3]
        self.spec['reviewed_plan_sha256'] = digest
        self.write()
        return digest

    def test_dry_run_no_lock_no_live_operation(self):
        with patch.object(ops, 'main', return_value=0) as cli, patch.object(job, 'exclusive_job') as lock, \
             contextlib.redirect_stdout(io.StringIO()) as output:
            self.assertEqual(job.main(['--job', str(self.job_file), '--dry-run']), 0)
            self.assertIn('PLAN_SHA256:', output.getvalue())
            self.assertNotIn('synthetic fixture', output.getvalue())
            cli.assert_called_once()
            self.assertIn('--dry-run', cli.call_args.args[0])
            lock.assert_not_called()

    def test_unreviewed_schedule_blocks_before_cli(self):
        with patch.object(ops, 'main') as cli, patch.object(job, 'exclusive_job') as lock:
            self.assertEqual(job.main(['--job', str(self.job_file), '--run']), 2)
            cli.assert_not_called()
            lock.assert_not_called()

    def test_approved_schedule_delegates_only_operational_backup(self):
        self.approve()
        with patch.object(job, 'exclusive_job', return_value=nullcontext()), patch.object(ops, 'main', return_value=0) as cli:
            self.assertEqual(job.execute(str(self.job_file), False), 0)
            self.assertEqual(cli.call_count, 2)
            self.assertIn('--dry-run', cli.call_args_list[0].args[0])
            command = cli.call_args_list[1].args[0]
            self.assertEqual(command[0], 'backup')
            self.assertIn('--dry-run-confirmed', command)
            self.assertEqual(command[command.index('--confirm')+1], self.cfg['compose_project'])
            self.assertEqual(command[command.index('--backup-phase')+1], 'operational')
            self.assertIn(KC, command)
            self.assertIn(PG, command)

    def test_review_digest_not_self_referential(self):
        digest = self.approve()
        self.assertEqual(job.plan(str(self.job_file))[3], digest)

    def test_changed_dotenv_invalidates_review(self):
        self.approve()
        self.env.write_text('changed synthetic fixture')
        with patch.object(ops, 'main') as cli, self.assertRaises(ops.Blocked):
            job.execute(str(self.job_file), False)
        cli.assert_not_called()

    def test_changed_ca_invalidates_review(self):
        self.approve()
        self.ca.write_text('changed')
        with self.assertRaises(ops.Blocked):
            job.execute(str(self.job_file), False)

    def test_changed_container_invalidates_review(self):
        self.approve()
        self.spec['container_id'] = 'd'*64
        self.write()
        with self.assertRaises(ops.Blocked):
            job.execute(str(self.job_file), False)

    def test_changed_implementation_invalidates_review(self):
        self.approve()
        original = job.ind.fingerprint
        def fingerprint(path):
            return 'changed' if Path(path).name == 'keycloak_recovery.py' else original(path)
        with patch.object(job.ind, 'fingerprint', side_effect=fingerprint), self.assertRaises(ops.Blocked):
            job.execute(str(self.job_file), False)

    def test_approval_reference_must_match_remote_target(self):
        self.spec['approval_ref'] = 'OTHER-CHANGE'
        self.write()
        with self.assertRaises(ops.Blocked):
            job.plan(str(self.job_file))

    def test_dry_run_failure_blocks_live(self):
        self.approve()
        with patch.object(job, 'exclusive_job', return_value=nullcontext()), patch.object(ops, 'main', return_value=2) as cli:
            self.assertEqual(job.execute(str(self.job_file), False), 2)
            cli.assert_called_once()

    def test_live_failure_propagated_no_retry(self):
        self.approve()
        with patch.object(job, 'exclusive_job', return_value=nullcontext()), patch.object(ops, 'main', side_effect=[0, 4]) as cli:
            self.assertEqual(job.execute(str(self.job_file), False), 4)
            self.assertEqual(cli.call_count, 2)

    def test_changes_during_dry_run_block_live(self):
        self.approve()
        def dry(command):
            self.env.write_text('different')
            return 0
        with patch.object(job, 'exclusive_job', return_value=nullcontext()), patch.object(ops, 'main', side_effect=dry) as cli:
            with self.assertRaises(ops.Blocked):
                job.execute(str(self.job_file), False)
            cli.assert_called_once()

    def test_native_strategy_binds_configuration_and_ca(self):
        native = self.root / 'db.json'
        native.write_text('fixture')
        self.spec.update(native_db_config=str(native), postgres_container_id=None)
        self.write()
        with patch.object(job.ind, 'load_native', return_value={'ca_file': str(self.ca)}):
            self.approve()
            command = job.plan(str(self.job_file))[4]
            self.assertIn('--native-db-config', command)
            self.assertNotIn('--postgres-container-id', command)
            native.write_text('changed')
            with self.assertRaises(ops.Blocked):
                job.execute(str(self.job_file), False)

    def test_invalid_strategy_and_unknown_fields(self):
        for update in ({'native_db_config': 'external'}, {'container_id': 'short'}, {'secret': 'fixture'},
                       {'approval_ref': None}, {'reviewed_plan_sha256': 'bad'}):
            with self.subTest(update=update):
                original = self.spec.copy()
                self.spec.update(update)
                self.write()
                with self.assertRaises(ops.Blocked):
                    job.read_job(str(self.job_file))
                self.spec = original

    def test_local_uses_existing_confirmation_without_remote_flag(self):
        self.spec['environment'] = 'local'
        self.cfg.update(environment='local', compose_project='sixpay-keycloak-kci07-linux',
                        direct_origin='https://direct.example.invalid:18643',
                        issuer_origin='https://issuer.example.invalid:18443', allowed_addresses=[], approval_ref=None)
        self.write()
        self.approve()
        with patch.object(job, 'exclusive_job', return_value=nullcontext()), patch.object(ops, 'main', return_value=0) as cli:
            self.assertEqual(job.execute(str(self.job_file), False), 0)
            self.assertNotIn('--dry-run-confirmed', cli.call_args.args[0])

    def test_production_profile_is_not_rewritten(self):
        self.spec['environment'] = 'production'
        self.cfg.update(environment='production', compose_project='sixpay-keycloak-production')
        self.write()
        self.approve()
        with patch.object(job, 'exclusive_job', return_value=nullcontext()), patch.object(ops, 'main', return_value=0) as cli:
            self.assertEqual(job.execute(str(self.job_file), False), 0)
            command = cli.call_args.args[0]
            self.assertEqual(command[command.index('--environment')+1], 'production')

    def test_non_linux_rejected(self):
        with patch.object(job.sys, 'platform', 'win32'), patch.object(job, 'plan') as plan:
            self.assertEqual(job.main(['--job', str(self.job_file), '--dry-run']), 2)
            plan.assert_not_called()


class PermissionTests(unittest.TestCase):
    def test_permission_matrix(self):
        path = Path('/private/fixture').resolve()
        for mode, owner, links, kind, allowed in (
            (0o600, 1000, 1, 'private', True), (0o640, 1000, 1, 'private', False),
            (0o600, 0, 1, 'private', False), (0o600, 1000, 2, 'private', False),
            (0o640, 0, 1, 'key', True), (0o644, 0, 1, 'key', False),
            (0o660, 1000, 1, 'key', False), (0o644, 0, 1, 'public', True),
            (0o666, 0, 1, 'public', False), (0o644, 999, 1, 'public', False)):
            with self.subTest(mode=mode, owner=owner, kind=kind), \
                 patch.object(ops, 'external_file', return_value=path), \
                 patch.object(Path, 'stat', return_value=Mock(st_mode=stat.S_IFREG | mode, st_uid=owner, st_nlink=links)), \
                 patch.object(perms.os, 'geteuid', return_value=1000, create=True), patch.object(perms.os, 'access', return_value=True):
                if allowed:
                    perms.audit_file(str(path), private=kind=='private', service_key=kind=='key')
                else:
                    with self.assertRaises(ops.Blocked):
                        perms.audit_file(str(path), private=kind=='private', service_key=kind=='key')

    @unittest.skipUnless(sys.platform.startswith('linux'), 'Real flock requires Linux')
    def test_real_lock_forbids_concurrent_holder_and_releases(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp)
            with job.exclusive_job(directory):
                with self.assertRaises(ops.Blocked):
                    with job.exclusive_job(directory):
                        self.fail('concurrent lock obtained')
            with job.exclusive_job(directory):
                self.assertTrue((directory / '.sixpay-iam-backup.lock').is_file())

    def test_templates_are_incomplete_and_environment_specific(self):
        root = ops.ROOT / 'config/linux'
        for env in ops.ENVIRONMENTS:
            cfg = json.loads((root / f'ops.{env}.example.json').read_text())
            spec = json.loads((root / f'backup.{env}.example.json').read_text())
            self.assertEqual(set(cfg), ops.FIELDS)
            self.assertEqual(set(spec), job.FIELDS)
            self.assertTrue(life.project_matches_environment(env, cfg['compose_project']))
            self.assertIsNone(spec['reviewed_plan_sha256'])
            self.assertIsNone(spec['container_id'])
        for name in ('final.docker.env.example', 'final.native.env.example'):
            entries = [line for line in (root / name).read_text().splitlines() if not line.startswith('#')]
            self.assertFalse(any(line.startswith('KC_BOOTSTRAP_ADMIN_') for line in entries))
            self.assertIn('KEYCLOAK_DB_PASSWORD=', entries)

    def test_timer_has_no_restore_or_reset(self):
        root = ops.ROOT / 'config/linux/systemd'
        service = (root / 'sixpay-iam-backup@.service').read_text()
        timer = (root / 'sixpay-iam-backup@.timer').read_text()
        self.assertIn('keycloak_backup_job.py', service)
        self.assertIn('--run', service)
        self.assertIn('UMask=0077', service)
        self.assertIn('Restart=no', service)
        self.assertIn('OnCalendar=*-*-* 02:00:00 UTC', timer)
        self.assertNotIn('--disposable-reset', service)


if __name__ == '__main__':
    unittest.main()
