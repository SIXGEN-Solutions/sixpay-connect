import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import keycloak_recovery as rec


class RecoveryTest(unittest.TestCase):
    def test_manifest_guards(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / 'archive.dump'
            p.write_bytes(b'archive')
            digest = hashlib.sha256(p.read_bytes()).hexdigest()
            m = p.with_suffix('.dump.json')
            data = dict(environment='local', image=rec.ops.IMAGE, database='keycloakdb',
                        phase='operational', archive_catalog='verified',
                        project='sixpay-keycloak-kci07-source', size=7, sha256=digest)
            m.write_text(json.dumps(data))
            p.chmod(0o600); m.chmod(0o600)
            cfg = dict(environment='local', compose_project='sixpay-keycloak-kci07-target')
            self.assertEqual(rec.check_manifest(p, cfg, digest), data)
            for key, value in [('phase','pre-retirement'), ('project',cfg['compose_project']),
                               ('size',8), ('sha256','0'*64), ('environment','production')]:
                with self.subTest(key=key):
                    m.write_text(json.dumps({**data,key:value}))
                    with self.assertRaises(rec.ops.Blocked):
                        rec.check_manifest(p,cfg,digest)
            m.write_text(json.dumps(data)); p.write_bytes(b'altered')
            with self.assertRaises(rec.ops.Blocked):
                rec.check_manifest(p,cfg,digest)

    def test_version_guard(self):
        with patch.object(rec.install,'read',return_value='150015'):
            self.assertEqual(rec.pg_version({},[]),150015)
        with patch.object(rec.install,'read',return_value='160001'):
            with self.assertRaises(rec.ops.Blocked): rec.pg_version({},[])

    def test_exclusive_sessions_guard(self):
        with patch.object(rec.install,'read',return_value='f'):
            with self.assertRaises(rec.ops.Blocked): rec.no_sessions({},[])

    def test_restore_existing_container_blocked(self):
        with patch.object(rec.install,'project_ids',return_value=['existing']):
            with self.assertRaises(rec.ops.Blocked): rec.restore({},None,[],None,None)


class RecoveryCliTest(unittest.TestCase):
    def invoke(self, operation, environment='local', *options):
        import contextlib
        import io
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            return rec.ops.main([operation, '--environment', environment, '--config', 'external.json', *options])

    def test_incomplete_and_remote_requests_rejected_before_config(self):
        with patch.object(rec.ops, 'load_config') as load, patch.object(rec, 'execute') as execute:
            for operation in ('backup', 'restore'):
                for environment in ('local', 'staging', 'production'):
                    self.assertEqual(self.invoke(operation, environment), 2)
            load.assert_not_called()
            execute.assert_not_called()

    def test_valid_backup_dispatches(self):
        common = ['--env-file', 'final.env', '--backup-dir', 'backups', '--dry-run']
        for strategy in (['--postgres-container-id', 'a'*64], ['--native-db-config', 'native.json']):
            with patch.object(rec.ops, 'load_config', return_value={}) as load, patch.object(rec, 'execute', return_value=0) as execute:
                self.assertEqual(self.invoke('backup', 'local', *common, *strategy, '--container-id', 'b'*64), 0)
                load.assert_called_once()
                execute.assert_called_once()

    def test_valid_restore_dispatches_and_missing_attestation_blocks(self):
        options = ['--env-file', 'final.env', '--backup-dir', 'backups', '--dry-run',
                   '--postgres-container-id', 'a'*64, '--archive', 'archive.dump', '--archive-sha256', 'b'*64]
        with patch.object(rec.ops, 'load_config', return_value={}) as load, patch.object(rec, 'execute', return_value=0) as execute:
            self.assertEqual(self.invoke('restore', 'local', *options), 2)
            load.assert_not_called()
            self.assertEqual(self.invoke('restore', 'local', *options, '--isolated-restore'), 0)
            load.assert_called_once()
            execute.assert_called_once()
