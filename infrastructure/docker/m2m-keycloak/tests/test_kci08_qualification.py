"""F05 cross-layer CLI qualification using synthetic external files, never live IAM."""
from contextlib import ExitStack, redirect_stdout, redirect_stderr
import hashlib
import io
import json
import os
from pathlib import Path
import socket
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
from uuid import UUID

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import keycloak_ops as ops
import keycloak_installation as ind
import keycloak_finalize as final
import keycloak_backup_job as job
import keycloak_linux_permissions as perms

KC, PG = 'a' * 64, 'b' * 64
MASTER, BOOT = str(UUID(int=1)), str(UUID(int=2))
# Public synthetic CA only. No private key or operational trust material.
CA = """-----BEGIN CERTIFICATE-----
MIIDLTCCAhWgAwIBAgIUUsV3mXCRh2EkEHN2PlXD46A3i04wDQYJKoZIhvcNAQEL
BQAwJjEkMCIGA1UEAwwbS0NJMDggRjA1IFRlc3QgRml4dHVyZSBPbmx5MB4XDTI2
MTIxOTE4MzI1NFoXDTM2MTIxNjE4MzI1NFowJjEkMCIGA1UEAwwbS0NJMDggRjA1
IFRlc3QgRml4dHVyZSBPbmx5MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKC
AQEA7dDYvZ2rzfBkRWLegZqosZbt/HlMJxQj628a0+HAvKWOd/gIq/eu6MU1WCaU
6P0cPl9J2FxzyisnEusUVeRyOc1owNjGxCs1zba92hSPugYTvwZk2kr2ydBsacYS
ERXQCz5Z7AEaa64422GPFqMN5n/iTjussEx1qH4cgrEMGmXymzcKvqheZLNlpFHf
YmDqp3n6xOGHXnd4dX7CUxgf7kxTv3b0c8r1TTxO+zPoGYesdQKDBCDmgK8LidOE
3xBcC//7HIqb5Pe2gDiZ6ArWKE8BYpCdV9I2Q8H/SVSQUu2loXMRb1FPz3//BWJi
dTuEkzGhJ0SIjBJe/jwnvl2gGQIDAQABo1MwUTAdBgNVHQ4EFgQUxATRujGL5iJt
TSMdCR/7jVks2xgwHwYDVR0jBBgwFoAUxATRujGL5iJtTSMdCR/7jVks2xgwDwYD
VR0TAQH/BAUwAwEB/zANBgkqhkiG9w0BAQsFAAOCAQEAwfAqN2vneSCUWf+m2mZN
v+vld4tAeL7X52jWafiuSMFkTLP5+x1FhPxdzYDAtSyen8qZP0OmhMDW1S3V4pjP
BrcXixq1H0cL0z1d/B7D2GUJyTxf0KEoOi3sF0ANpsOCDw1gqDgHL6dfRuhroPFG
PFKxL1kSxMloE8kGMjd/IVakoyv0xTwDmOz/13hxFxAEfrEo0yL+sOUUg4FjYTp8
TCmurLfE/gEO3dxEd8lu1ZvAPDxuMWyFe04UNuhy7o1cxUIbGK0mMwoNPhdYjCTq
/tcB9/TLKswkV5ak7i1JsR7dx+hKElu4DgESHlUTag+xe8mCUGYncNu7oBy/Xccv
4g==
-----END CERTIFICATE-----
"""


class QualificationTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve()
        # Use actual external-file validation, including on Windows.
        self.assertFalse(self.root.is_relative_to(ops.REPO.resolve()))
        self.backups = self.root / 'backups'
        self.backups.mkdir(mode=0o700)
        self.ca = self.write('fixture-ca.pem', CA)
        self.initial = self.write('initial.env', 'KC_BOOTSTRAP_ADMIN_USERNAME=fixture\n')
        self.final = self.write('final.env', '# synthetic bootstrap-free file\n')
        self.native = self.write('db.json', dict(host='pg.fixture.invalid', address='10.20.30.40',
                                 port=5432, ca_file=self.ca, approval_ref='FIXTURE-DB'))
        self.ids = self.write('ids.json', {name: str(UUID(int=i+1)) for i, name in enumerate(
            sorted({'master', 'human', 'realm', 'client', 'service'} | ind.SCOPES))})
        stack = ExitStack()
        self.addCleanup(stack.close)
        # A swallowed AssertionError must still fail the test at teardown.
        for obj, method in ((subprocess, 'run'), (subprocess, 'Popen'),
                            (socket, 'getaddrinfo'), (socket, 'create_connection'),
                            (socket.socket, 'connect'), (socket.socket, 'connect_ex')):
            guard = stack.enter_context(patch.object(obj, method, side_effect=AssertionError('external I/O forbidden')))
            self.addCleanup(guard.assert_not_called)

    def write(self, name, value):
        path = self.root / name
        path.write_text(value if isinstance(value, str) else json.dumps(value), encoding='utf-8')
        if os.name != 'nt':
            path.chmod(0o600)
        return str(path)

    def config(self, profile, **changes):
        project = ('sixpay-keycloak-kci07-disposable-f05' if profile == 'local'
                   else 'sixpay-keycloak-' + profile + '-f05')
        cfg = dict(environment=profile, compose_project=project, docker_context='default',
                   direct_origin='https://direct.fixture.invalid:28643',
                   issuer_origin='https://issuer.fixture.invalid:28443' if profile == 'local'
                   else 'https://issuer.fixture.invalid',
                   ca_file=self.ca, allowed_addresses=[] if profile == 'local' else ['10.20.30.50'],
                   approval_ref=None if profile == 'local' else 'FIXTURE-CHANGE')
        cfg.update(changes)
        self.cfg = cfg
        self.config_file = self.write('ops.json', cfg)
        return ['--environment', profile, '--config', self.config_file]

    def strategy(self, native):
        return ['--native-db-config', self.native] if native else ['--postgres-container-id', PG]

    def archive(self, profile, phase='pre-upgrade', **changes):
        path = self.backups / 'fixture.dump'
        # Only manifest/bytes validation, NOT a claim of pg_restore catalog validity.
        path.write_bytes(b'F05 synthetic archive bytes')
        digest = hashlib.sha256(path.read_bytes()).hexdigest()
        source = ('sixpay-keycloak-kci07-source' if profile == 'local'
                  else 'sixpay-keycloak-' + profile + '-source')
        data = dict(project=source, environment=profile, image=ops.IMAGE, database='keycloakdb',
                    phase=phase, archive_catalog='verified', size=path.stat().st_size, sha256=digest)
        data.update(changes)
        manifest = path.with_suffix('.dump.json')
        manifest.write_text(json.dumps(data), encoding='utf-8')
        evidence = path.with_suffix('.dump.evidence.json')
        evidence.write_text(json.dumps(dict(sha256=digest, postgres_version_num=150019)), encoding='utf-8')
        if os.name != 'nt':
            for item in (path, manifest, evidence):
                item.chmod(0o600)
        return ['--archive', str(path), '--archive-sha256', digest,
                '--source-project', source, '--isolated-restore']

    def invoke(self, entry, args, expected=0, message='PLAN_ONLY'):
        with redirect_stdout(io.StringIO()) as stdout, redirect_stderr(io.StringIO()) as stderr:
            code = entry(args)
        output = stdout.getvalue() + stderr.getvalue()
        self.assertEqual(code, expected, output)
        self.assertIn(message, output)
        return output

    def commands(self, profile, native):
        db = self.strategy(native)
        kc = ['--container-id', KC]
        env = ['--env-file', self.final]
        backup = ['--backup-dir', str(self.backups)]
        restore = self.archive(profile)
        candidate = ['--candidate-image', 'quay.io/keycloak/keycloak:99.0.0@sha256:' + 'c'*64,
                     '--change-ref', 'FIXTURE-CHANGE', '--qualification-ref', 'FIXTURE-COMPAT']
        final_args = kc + db + env + ['--expected-ids', self.ids, '--bootstrap-user', 'fixture-admin']
        return {
            'install': db + ['--env-file', self.initial, '--deploy'],
            'initialize': kc + db + ['--env-file', self.initial, '--final-env-file', self.final,
                        '--master-id', MASTER, '--bootstrap-id', BOOT, '--bootstrap-user', 'fixture-admin'] + backup,
            'start': kc + db + (env if native or profile != 'local' else []),
            'stop': kc + db,
            'restart': kc + db + (env if native or profile != 'local' else []),
            'verify': kc if profile != 'local' else [],
            'backup': kc + db + env + backup,
            'restore': db + env + backup + restore,
            'upgrade': kc + db + env + backup + candidate,
            'rollback': db + env + backup + restore + ['--change-ref', 'FIXTURE-CHANGE'],
            'finalize': final_args,
        }

    def test_all_profiles_and_database_strategies_cli_dry_run(self):
        for profile in ops.ENVIRONMENTS:
            base = self.config(profile)
            for native in (False, True):
                for operation, args in self.commands(profile, native).items():
                    with self.subTest(profile=profile, native=native, operation=operation):
                        entry = final.main if operation == 'finalize' else ops.main
                        prefix = [] if operation == 'finalize' else [operation]
                        self.invoke(entry, prefix + base + args + ['--dry-run'])

    def test_remote_live_missing_review_rejected_before_io(self):
        for profile in ('staging', 'production'):
            base = self.config(profile)
            for native in (False, True):
                for operation, args in self.commands(profile, native).items():
                    if operation == 'verify':
                        continue
                    with self.subTest(profile=profile, native=native, operation=operation):
                        entry = final.main if operation == 'finalize' else ops.main
                        prefix = [] if operation == 'finalize' else [operation]
                        self.invoke(entry, prefix + base + args + ['--confirm', self.cfg['compose_project']],
                                    2, 'Prior successful dry-run attestation required')

    def test_remote_wrong_confirmation_rejected_before_io(self):
        for profile in ('staging', 'production'):
            base = self.config(profile)
            for native in (False, True):
                for op in ('stop', 'backup', 'restore', 'finalize'):
                    with self.subTest(profile=profile, native=native, operation=op):
                        args = self.commands(profile, native)[op]
                        entry = final.main if op == 'finalize' else ops.main
                        self.invoke(entry, ([] if op == 'finalize' else [op]) + base + args +
                                    ['--dry-run-confirmed', '--confirm', 'wrong-project'], 2,
                                    'Explicit project confirmation required')

    def test_remote_config_denials(self):
        for profile in ('staging', 'production'):
            other = 'production' if profile == 'staging' else 'staging'
            for changes, reason in (
                ({'environment': other}, 'Environment mismatch'),
                ({'compose_project': 'sixpay-keycloak-' + other}, 'Dedicated environment-specific'),
                ({'allowed_addresses': []}, 'Remote mode requires'),
                ({'allowed_addresses': ['8.8.8.8']}, 'Remote mode requires'),
                ({'approval_ref': None}, 'Recorded external approval'),
                ({'direct_origin': 'https://10.20.30.1:28643'}, 'Direct endpoint must be loopback'),
                ({'issuer_origin': 'https://direct.fixture.invalid'}, 'distinct hostnames'),
            ):
                with self.subTest(profile=profile, changes=changes):
                    base = self.config(profile, **changes)
                    self.invoke(ops.main, ['stop'] + base + self.strategy(False) +
                                ['--container-id', KC, '--dry-run'], 2, reason)

    def test_remote_database_strategy_is_exclusive(self):
        for profile in ('staging', 'production'):
            base = self.config(profile)
            for strategy in ([], self.strategy(False) + self.strategy(True)):
                self.invoke(ops.main, ['stop'] + base + strategy + ['--container-id', KC, '--dry-run'],
                            2, 'Choose exactly one database strategy')

    def test_remote_native_public_address_blocked(self):
        self.native = self.write('db.json', dict(host='pg.fixture.invalid', address='8.8.8.8',
                                 port=5432, ca_file=self.ca, approval_ref='FIXTURE-DB'))
        for profile in ('staging', 'production'):
            self.invoke(ops.main, ['stop'] + self.config(profile) + self.strategy(True) +
                        ['--container-id', KC, '--dry-run'], 2, 'Exact RFC1918')

    def test_restore_provenance_and_rollback_phase(self):
        for profile in ('staging', 'production'):
            base = self.config(profile)
            args = ['--env-file', self.final, '--backup-dir', str(self.backups)] + self.strategy(False)
            for changes in ({'environment': 'local'}, {'project': self.cfg['compose_project']}):
                self.invoke(ops.main, ['restore'] + base + args + self.archive(profile, **changes) +
                            ['--dry-run'], 2, 'Archive provenance or compatibility mismatch')
            self.invoke(ops.main, ['rollback'] + base + args + self.archive(profile, phase='operational') +
                        ['--change-ref', 'FIXTURE-CHANGE', '--dry-run'], 2, 'pre-upgrade archive')

    def test_restore_changed_bytes_and_version(self):
        for profile in ('staging', 'production'):
            base = self.config(profile)
            args = ['restore'] + base + ['--env-file', self.final, '--backup-dir', str(self.backups)] + self.strategy(False)
            restore = self.archive(profile)
            (self.backups / 'fixture.dump').write_bytes(b'changed bytes')
            self.invoke(ops.main, args + restore + ['--dry-run'], 2, 'Archive checksum or size mismatch')
            restore = self.archive(profile)
            (self.backups / 'fixture.dump.evidence.json').write_text(json.dumps(
                dict(sha256=restore[3], postgres_version_num=160000)), encoding='utf-8')
            self.invoke(ops.main, args + restore + ['--dry-run'], 2, 'PostgreSQL version evidence mismatch')

    def test_reset_denial_remote_and_disposable_local_plan(self):
        for profile in ('staging', 'production'):
            self.invoke(ops.main, ['reset'] + self.config(profile) + ['--dry-run'], 2, 'Reset forbidden outside LOCAL')
        base = self.config('local')
        args = ['reset'] + base + self.strategy(False) + ['--container-id', KC, '--env-file', self.final,
                '--backup-dir', str(self.backups), '--reset-volume', self.cfg['compose_project'] + '-pgdata',
                '--disposable-reset', '--change-ref', 'FIXTURE-CHANGE', '--dry-run']
        self.invoke(ops.main, args)

    def test_actual_upgrade_never_admitted(self):
        for profile in ('local', 'staging', 'production'):
            base = self.config(profile)
            args = self.commands(profile, False)['upgrade']
            self.invoke(ops.main, ['upgrade'] + base + args + ['--maintenance-reviewed',
                        '--confirm', self.cfg['compose_project']] +
                        ([] if profile == 'local' else ['--dry-run-confirmed']), 2, 'Actual upgrade blocked')

    @unittest.skipUnless(sys.platform.startswith('linux'), 'Requires actual Linux file ownership and permissions')
    def test_linux_permissions_and_scheduled_backup_real_cli(self):
        for profile in ('staging', 'production'):
            self.config(profile)
            for native in (False, True):
                with self.subTest(profile=profile, native=native):
                    spec = dict(environment=profile, ops_config=self.config_file, env_file=self.final,
                                backup_dir=str(self.backups), container_id=KC,
                                postgres_container_id=None if native else PG,
                                native_db_config=self.native if native else None,
                                approval_ref=self.cfg['approval_ref'], reviewed_plan_sha256=None)
                    file = self.write('job.json', spec)
                    self.invoke(perms.main, ['--private-file', file, '--private-file', self.config_file,
                                '--public-file', self.ca, '--backup-dir', str(self.backups)], 0, 'PASS:')
                    output = self.invoke(job.main, ['--job', file, '--dry-run'], 0, 'PLAN_SHA256:')
                    self.assertIn('PLAN_ONLY', output)
                    self.invoke(job.main, ['--job', file, '--run'], 2, 'No matching reviewed backup plan')
                    spec['reviewed_plan_sha256'] = job.plan(file)[3]
                    self.write('job.json', spec)
                    Path(self.final).write_text('# changed fixture', encoding='utf-8')
                    self.invoke(job.main, ['--job', file, '--run'], 2, 'No matching reviewed backup plan')
                    Path(self.final).write_text('# synthetic bootstrap-free file\n', encoding='utf-8')
                    Path(file).chmod(0o666)
                    self.invoke(job.main, ['--job', file, '--dry-run'], 2, 'Private operator file')
                    self.assertFalse((self.backups / '.sixpay-iam-backup.lock').exists())


if __name__ == '__main__':
    unittest.main()
