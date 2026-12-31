"""KCI08-F03: offline and mocked recovery/maintenance admission across profiles."""
import argparse
import hashlib
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import keycloak_ops as ops
import keycloak_lifecycle as life
import keycloak_installation as ind
import keycloak_recovery as rec
import keycloak_maintenance as maint

KC = 'a' * 64
PG = 'b' * 64
CANDIDATE = 'quay.io/keycloak/keycloak:27.0.0@sha256:' + 'c' * 64


class RecoveryProfiles(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.directory = Path(tmp.name).resolve()
        self.archive = self.directory / 'fixture.dump'
        self.archive.write_bytes(b'synthetic archive')
        self.archive.chmod(0o600)
        self.sha = hashlib.sha256(self.archive.read_bytes()).hexdigest()
        self.manifest = self.archive.with_suffix('.dump.json')
        self.evidence = self.archive.with_suffix('.dump.evidence.json')
        self.env = self.directory / 'final.env'
        self.env.touch()
        self.env.chmod(0o600)
        self.cfg = self.config('staging')
        self.write_manifest()
        self.write_evidence()
        self.model = {'services': {'keycloak': {'environment': dict.fromkeys(ind.BOOTSTRAP)}}}

    def config(self, env):
        return dict(environment=env, compose_project='sixpay-keycloak-' + env + '-recovery',
                    direct_origin='https://direct.example.invalid:8443',
                    issuer_origin='https://issuer.example.invalid', docker_context='default',
                    allowed_addresses=['10.0.0.20'], approval_ref='CHG-TEST', ca_file=str(self.env))

    def source(self, env):
        return 'sixpay-keycloak-' + env

    def write_manifest(self, env='staging', phase='operational', **kw):
        value = dict(environment=env, project=self.source(env), image=ops.IMAGE, database='keycloakdb',
                     phase=phase, archive_catalog='verified', size=self.archive.stat().st_size, sha256=self.sha)
        self.manifest.write_text(json.dumps({**value, **kw}), encoding='utf-8')
        self.manifest.chmod(0o600)

    def write_evidence(self, **kw):
        self.evidence.write_text(json.dumps({'sha256': self.sha, 'postgres_version_num': 150019, **kw}),
                                 encoding='utf-8')
        self.evidence.chmod(0o600)

    def args(self, operation, environment='staging', **kw):
        restoring = operation in ('restore', 'rollback')
        defaults = dict(operation=operation, environment=environment, env_file=str(self.env),
                        backup_dir=str(self.directory), native_db_config=None,
                        postgres_container_id=PG, container_id=None if restoring else KC,
                        deploy=False, final_env_file=None, master_id=None, bootstrap_id=None, bootstrap_user=None,
                        backup_phase='operational', dry_run=True, confirm=None, dry_run_confirmed=False,
                        maintenance_reviewed=False, candidate_image=CANDIDATE if operation == 'upgrade' else None,
                        change_ref='CHG-TEST' if operation in ('upgrade', 'rollback') else None,
                        qualification_ref='QUAL-TEST' if operation == 'upgrade' else None,
                        archive=str(self.archive) if restoring else None,
                        archive_sha256=self.sha if restoring else None,
                        source_project=self.source(environment) if restoring else None,
                        isolated_restore=restoring, source_pg15_confirmed=False,
                        reset_volume=None, disposable_reset=False, prepare_upgrade=False)
        return argparse.Namespace(**{**defaults, **kw})

    def live(self, operation, **kw):
        return self.args(operation, dry_run=False, dry_run_confirmed=True,
                         confirm=self.cfg['compose_project'], maintenance_reviewed=operation in ('upgrade', 'rollback'), **kw)

    def test_offline_all_profiles_and_database_strategies(self):
        for env in ('staging', 'production'):
            cfg = self.config(env)
            for op in ('backup', 'restore', 'upgrade', 'rollback'):
                self.write_manifest(env, 'pre-upgrade' if op == 'rollback' else 'operational')
                for native in (False, True):
                    with self.subTest(env=env, op=op, native=native), \
                         patch.object(ind, 'load_native', return_value={'host': 'fixture'}), \
                         patch.object(ind, 'storage_guard') as guard, patch.object(life, 'prepare') as prepare:
                        a = self.args(op, env, **({'native_db_config': 'native', 'postgres_container_id': None} if native else {}))
                        execute = rec.execute if op in ('backup', 'restore') else maint.execute
                        self.assertEqual(execute(cfg, a), 0)
                        guard.assert_not_called()
                        prepare.assert_not_called()

    def test_nonlocal_live_requires_review_before_io(self):
        for op in ('backup', 'restore', 'upgrade', 'rollback'):
            self.write_manifest(phase='pre-upgrade' if op == 'rollback' else 'operational')
            execute = rec.execute if op in ('backup', 'restore') else maint.execute
            with patch.object(ind, 'storage_guard') as guard, patch.object(life, 'prepare') as prepare:
                with self.assertRaises(ops.Blocked):
                    execute(self.cfg, self.args(op, dry_run=False, confirm=self.cfg['compose_project'],
                                                maintenance_reviewed=True, prepare_upgrade=op == 'upgrade'))
                guard.assert_not_called()
                prepare.assert_not_called()

    def test_live_requires_linux_and_exact_confirmation(self):
        for op in ('backup', 'restore', 'upgrade', 'rollback'):
            self.write_manifest(phase='pre-upgrade' if op == 'rollback' else 'operational')
            execute = rec.execute if op in ('backup', 'restore') else maint.execute
            a = self.live(op, prepare_upgrade=op == 'upgrade')
            with patch.object(ind, 'storage_guard') as storage, patch.object(life, 'prepare') as prepare:
                with patch.object(ops.sys, 'platform', 'win32'), self.assertRaises(ops.Blocked):
                    execute(self.cfg, a)
                a.confirm = 'different-project'
                with self.assertRaises(ops.Blocked):
                    execute(self.cfg, a)
                storage.assert_not_called()
                prepare.assert_not_called()

    def test_nonlocal_manifest_provenance(self):
        self.assertEqual(rec.check_manifest(self.archive, self.cfg, self.sha, self.source('staging'))['project'],
                         self.source('staging'))
        for values in ({'environment': 'production'}, {'project': self.cfg['compose_project']},
                       {'project': 'sixpay-keycloak-production'}, {'project': 'sixpay-keycloak-kci07-test'},
                       {'phase': 'pre-retirement'}, {'image': 'unapproved'}, {'database': 'businessdb'}):
            with self.subTest(values=values):
                self.write_manifest(**values) if 'environment' not in values else self.write_manifest(environment='production')
                with self.assertRaises(ops.Blocked):
                    rec.check_manifest(self.archive, self.cfg, self.sha, self.source('staging'))
        self.write_manifest()
        for source in (None, 'sixpay-keycloak-staging-other'):
            with self.assertRaises(ops.Blocked):
                rec.check_manifest(self.archive, self.cfg, self.sha, source)

    def test_cross_environment_archive_never_accepted(self):
        self.write_manifest('production')
        with self.assertRaises(ops.Blocked):
            rec.check_manifest(self.archive, self.cfg, self.sha, self.source('production'))

    def test_invalid_or_missing_source_before_config(self):
        for op in ('restore', 'rollback'):
            fn = rec.validate_args if op == 'restore' else maint.validate_args
            for source in (None, 'sixpay-keycloak-production', 'sixpay-keycloak-kci07-test'):
                with self.assertRaises(ops.Blocked):
                    fn(self.args(op, source_project=source))

    def test_version_evidence_validated_offline(self):
        for values in ({'sha256': 'd' * 64}, {'postgres_version_num': 160001}, {'postgres_version_num': '150019'}):
            self.write_evidence(**values)
            with self.assertRaises(ops.Blocked):
                rec.execute(self.cfg, self.args('restore'))
        self.evidence.unlink()
        with self.assertRaises(ops.Blocked):
            rec.execute(self.cfg, self.args('restore'))
        self.assertEqual(rec.execute(self.cfg, self.args('restore', source_pg15_confirmed=True)), 0)

    def test_rollback_only_pre_upgrade_archive(self):
        with self.assertRaises(ops.Blocked):
            maint.execute(self.cfg, self.args('rollback'))
        self.write_manifest(phase='pre-upgrade')
        self.assertEqual(maint.execute(self.cfg, self.args('rollback')), 0)

    def test_live_backup_and_restore_route_with_both_strategies(self):
        for op in ('backup', 'restore'):
            for native in (False, True):
                with self.subTest(op=op, native=native), patch.object(ops.sys, 'platform', 'linux'), \
                     patch.object(ind, 'load_native', return_value={'host': 'fixture'}), \
                     patch.object(ind, 'storage_guard') as storage, \
                     patch.object(life, 'prepare', return_value=(['compose'], self.model)), \
                     patch.object(ind, 'readiness') as ready, patch.object(rec, op, return_value=0) as operation:
                    a = self.live(op, **({'native_db_config': 'native', 'postgres_container_id': None} if native else {}))
                    self.assertEqual(rec.execute(self.cfg, a), 0)
                    storage.assert_called_once()
                    ready.assert_called_once()
                    operation.assert_called_once()

    def test_backup_requires_bootstrap_free_model(self):
        model = {'services': {'keycloak': {'environment': {ind.BOOTSTRAP[0]: 'fixture'}}}}
        with patch.object(ops.sys, 'platform', 'linux'), patch.object(ind, 'storage_guard'), \
             patch.object(life, 'prepare', return_value=([], model)), patch.object(ind, 'readiness') as ready, \
             patch.object(rec, 'backup') as backup:
            with self.assertRaises(ops.Blocked):
                rec.execute(self.cfg, self.live('backup'))
            ready.assert_not_called()
            backup.assert_not_called()

    def test_upgrade_preparation_only_exact_id(self):
        a = self.live('upgrade', prepare_upgrade=True)
        with patch.object(ops.sys, 'platform', 'linux'), patch.object(maint, 'checked_model', return_value=([], self.model)), \
             patch.object(ops, 'verify_docker') as verify, patch.object(ops, 'verify_http'), \
             patch.object(rec, 'backup', return_value=0) as backup, patch.object(life, 'run') as run:
            self.assertEqual(maint.execute(self.cfg, a), 0)
            verify.assert_called_once_with(self.cfg, KC)
            self.assertEqual(backup.call_args.args[1].backup_phase, 'pre-upgrade')
            run.assert_not_called()

    def test_actual_upgrade_blocked_even_with_approvals(self):
        with self.assertRaises(ops.Blocked):
            maint.validate_args(self.live('upgrade'))

    def test_live_rollback_preserves_review_and_archive_phase(self):
        self.write_manifest(phase='pre-upgrade')
        with patch.object(ops.sys, 'platform', 'linux'), patch.object(rec, 'execute', return_value=0) as execute:
            a = self.live('rollback')
            self.assertEqual(maint.execute(self.cfg, a), 0)
            forwarded = execute.call_args.args[1]
            self.assertEqual(forwarded.operation, 'restore')
            self.assertEqual(forwarded.required_archive_phase, 'pre-upgrade')
            self.assertEqual(forwarded.source_project, a.source_project)
            self.assertTrue(forwarded.dry_run_confirmed)

    def test_restore_keeps_rollback_phase_required_at_sql_stage(self):
        a = self.live('rollback')
        a.required_archive_phase = 'pre-upgrade'
        with patch.object(ind, 'project_ids', return_value=[]), patch.object(rec, 'pg_version') as version:
            with self.assertRaises(ops.Blocked):
                rec.restore(self.cfg, a, [], self.archive, None)
            version.assert_not_called()

    def test_restore_transaction_and_no_keycloak_start(self):
        a = self.live('restore')
        with patch.object(ind, 'project_ids', return_value=[]) as ids, patch.object(rec, 'pg_version', return_value=150020), \
             patch.object(ind, 'require_empty_db') as empty, patch.object(rec, 'no_sessions') as sessions, \
             patch.object(rec, 'catalog'), patch.object(ind, 'storage_guard'), \
             patch.object(ind, 'docker_call', return_value=Mock(returncode=0)) as call, \
             patch.object(ind, 'read', return_value='2'), patch.object(life, 'run') as run:
            self.assertEqual(rec.restore(self.cfg, a, ['compose'], self.archive, None), 0)
            self.assertEqual(ids.call_count, 2)
            self.assertEqual(empty.call_count, 2)
            self.assertEqual(sessions.call_count, 2)
            command = call.call_args.args[1]
            self.assertIn('pg_restore', command)
            for flag in ('--single-transaction', '--exit-on-error', '--no-owner', '--no-privileges'):
                self.assertIn(flag, command)
            for flag in ('--clean', '--create'):
                self.assertNotIn(flag, command)
            run.assert_not_called()

    def test_restore_blocks_nonempty_or_active_sessions(self):
        for function in ('empty', 'sessions'):
            with patch.object(ind, 'project_ids', return_value=[]), patch.object(rec, 'pg_version', return_value=150020), \
                 patch.object(ind, 'require_empty_db', side_effect=ops.Blocked('nonempty') if function == 'empty' else None), \
                 patch.object(rec, 'no_sessions', side_effect=ops.Blocked('sessions') if function == 'sessions' else None), \
                 patch.object(ind, 'docker_call') as call:
                with self.assertRaises(ops.Blocked):
                    rec.restore(self.cfg, self.live('restore'), [], self.archive, None)
                call.assert_not_called()

    def test_restore_rejects_downgrade_postgres_minor(self):
        with patch.object(ind, 'project_ids', return_value=[]), patch.object(rec, 'pg_version', return_value=150018), \
             patch.object(ind, 'require_empty_db') as empty:
            with self.assertRaises(ops.Blocked):
                rec.restore(self.cfg, self.live('restore'), [], self.archive, None)
            empty.assert_not_called()

    def test_restore_failure_uncertain_without_retry(self):
        with patch.object(ind, 'project_ids', return_value=[]), patch.object(rec, 'pg_version', return_value=150020), \
             patch.object(ind, 'require_empty_db'), patch.object(rec, 'no_sessions'), patch.object(rec, 'catalog'), \
             patch.object(ind, 'storage_guard'), patch.object(ind, 'docker_call', return_value=Mock(returncode=1)) as call:
            with self.assertRaises(life.Uncertain):
                rec.restore(self.cfg, self.live('restore'), [], self.archive, None)
            call.assert_called_once()

    def test_reset_remote_blocked_at_both_guards(self):
        for env in ('staging', 'production'):
            with self.assertRaises(ops.Blocked):
                maint.validate_args(self.args('reset', env))
            with self.assertRaises(ops.Blocked):
                maint.reset_scope(self.config(env), self.args('reset', env))

    def test_cli_review_and_source_admission(self):
        base = ['--environment', 'staging', '--config', 'external', '--env-file', 'external.env',
                '--backup-dir', 'backups', '--postgres-container-id', PG]
        with patch.object(ops, 'load_config', return_value=self.cfg) as load, patch.object(rec, 'execute', return_value=0) as execute:
            self.assertEqual(ops.main(['backup', *base, '--container-id', KC, '--confirm', self.cfg['compose_project']]), 2)
            load.assert_not_called()
            self.assertEqual(ops.main(['backup', *base, '--container-id', KC, '--dry-run']), 0)
            execute.assert_called_once()
            restore = ['restore', *base, '--archive', 'external.dump', '--archive-sha256',
                       self.sha, '--isolated-restore', '--dry-run']
            self.assertEqual(ops.main(restore), 2)
            self.assertEqual(ops.main(restore + ['--source-project', self.source('staging')]), 0)
        with patch.object(ops, 'load_config', return_value=self.cfg), patch.object(maint, 'execute', return_value=0) as execute:
            self.assertEqual(ops.main(['upgrade', *base, '--container-id', KC, '--candidate-image', CANDIDATE,
                                      '--change-ref', 'CHG', '--qualification-ref', 'QUAL', '--dry-run']), 0)
            execute.assert_called_once()


if __name__ == '__main__':
    unittest.main()
