"""F02 admission and orchestration regressions; no real Docker or network."""
import argparse
from contextlib import ExitStack
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch
from uuid import UUID

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import iam_target
import keycloak_ops as ops
import keycloak_installation as ind
import keycloak_lifecycle as life
import keycloak_finalize as final
import keycloak_recovery as recovery

KC = 'a' * 64
PG = 'b' * 64
MASTER = str(UUID(int=1))
BOOT = str(UUID(int=2))


class MultiEnvironmentTests(unittest.TestCase):
    def setUp(self):
        stack = ExitStack()
        self.addCleanup(stack.close)
        self.mock = stack.enter_context
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.path = Path(tmp.name)
        for name in ('initial.env', 'final.env', 'ca.pem'):
            (self.path / name).touch()
        self.cfg = dict(environment='staging', compose_project='sixpay-keycloak-staging',
                        direct_origin='https://direct.example.invalid:8443',
                        issuer_origin='https://issuer.example.invalid',
                        ca_file=str(self.path / 'ca.pem'), docker_context='default',
                        allowed_addresses=['10.0.0.20'], approval_ref='CHG-TEST')
        self.mock(patch.object(ops, 'external_file', side_effect=Path))
        self.mock(patch.object(ind, 'protected_dir', side_effect=Path))
        self.docker = self.mock(patch.object(ops, 'docker', side_effect=AssertionError('unexpected Docker')))
        self.http = self.mock(patch.object(ops, 'http_reader', side_effect=AssertionError('unexpected HTTP')))
        self.run = self.mock(patch.object(life, 'run', side_effect=AssertionError('unexpected mutation')))
        self.mock(patch.object(ops.sys, 'platform', 'linux'))

    def args(self, op, **kw):
        values = dict(operation=op, deploy=op == 'install', native_db_config=None,
                      postgres_container_id=PG, container_id=None if op == 'install' else KC,
                      env_file=str(self.path / 'initial.env') if op in ('install', 'initialize') else
                      str(self.path / 'final.env') if op in ('start', 'restart') else None,
                      dry_run=True, dry_run_confirmed=False, confirm=None,
                      master_id=None, bootstrap_id=None, bootstrap_user=None,
                      backup_dir=None, final_env_file=None)
        if op == 'initialize':
            values.update(master_id=MASTER, bootstrap_id=BOOT, bootstrap_user='temp-admin',
                          backup_dir=str(self.path), final_env_file=str(self.path / 'final.env'))
        return argparse.Namespace(**{**values, **kw})

    def test_all_remote_offline_operations(self):
        for env in ('staging', 'production'):
            cfg = {**self.cfg, 'environment': env, 'compose_project': 'sixpay-keycloak-' + env}
            for op in ('install', 'initialize', 'start', 'stop', 'restart'):
                for native in (False, True):
                    args = self.args(op, **({'native_db_config': 'native', 'postgres_container_id': None} if native else {}))
                    with self.subTest(env=env, op=op, native=native), patch.object(ind, 'load_native', return_value={'host': 'test'}):
                        self.assertEqual(ind.execute(cfg, args), 0)
        self.docker.assert_not_called()
        self.http.assert_not_called()
        self.run.assert_not_called()

    def test_remote_project_and_ports_are_separated(self):
        life.guard(self.cfg)
        for updates in ({'compose_project': 'sixpay-keycloak-production'},
                        {'compose_project': 'sixpay-keycloak-kci07-disposable-test'},
                        {'approval_ref': None}, {'allowed_addresses': []},
                        {'direct_origin': 'https://issuer.example.invalid:8443'},
                        {'direct_origin': 'https://direct.example.invalid:443'}):
            with self.subTest(updates=updates), self.assertRaises(ops.Blocked):
                life.guard({**self.cfg, **updates})

    def test_review_and_confirmation_before_storage(self):
        with patch.object(ind, 'storage_guard') as storage:
            for kw in ({'dry_run': False}, {'dry_run': False, 'dry_run_confirmed': True},
                       {'dry_run_confirmed': True}):
                with self.assertRaises(ops.Blocked):
                    ind.execute(self.cfg, self.args('stop', **kw))
            with patch.object(ops.sys, 'platform', 'win32'), self.assertRaises(ops.Blocked):
                ind.execute(self.cfg, self.args('stop', dry_run=False, dry_run_confirmed=True,
                                               confirm=self.cfg['compose_project']))
            storage.assert_not_called()

    def test_authorized_remote_install_and_initialize_dispatch(self):
        for op in ('install', 'initialize'):
            for native in (False, True):
                with patch.object(ind, 'storage_guard') as storage, patch.object(ind, op, return_value=0) as operation, \
                     patch.object(ind, 'load_native', return_value={'host': 'test'}):
                    args = self.args(op, dry_run=False, dry_run_confirmed=True, confirm=self.cfg['compose_project'],
                                     **({'native_db_config': 'native', 'postgres_container_id': None} if native else {}))
                    self.assertEqual(ind.execute(self.cfg, args), 0)
                    storage.assert_called_once()
                    operation.assert_called_once()

    def test_remote_start_and_restart_require_readiness_and_match(self):
        for op in ('start', 'restart'):
            args = self.args(op, dry_run=False, dry_run_confirmed=True, confirm=self.cfg['compose_project'])
            with patch.object(ind, 'storage_guard') as storage, patch.object(life, 'prepare', return_value=([], {})), \
                 patch.object(life, 'target'), patch.object(ind, 'match_runtime') as match, \
                 patch.object(ind, 'readiness') as ready, patch.object(life, 'change_state', return_value=0) as change:
                self.assertEqual(ind.execute(self.cfg, args), 0)
                self.assertEqual(storage.call_count, 2)
                match.assert_called_once_with(self.cfg, KC, {}, False)
                ready.assert_called_once_with(self.cfg, [], None)
                change.assert_called_once_with(self.cfg, args, native=None)
            with self.assertRaises(ops.Blocked):
                ind.execute(self.cfg, self.args(op, env_file=None))

    def test_stop_does_not_require_dotenv_or_recreate(self):
        args = self.args('stop', dry_run=False, dry_run_confirmed=True, confirm=self.cfg['compose_project'])
        with patch.object(ind, 'storage_guard') as storage, patch.object(life, 'change_state', return_value=0) as change:
            self.assertEqual(ind.execute(self.cfg, args), 0)
            storage.assert_called_once_with(self.cfg, args, None, KC, running=False)
            change.assert_called_once_with(self.cfg, args, native=None)

    def test_remote_child_flags(self):
        args = self.args('initialize', dry_run=False, dry_run_confirmed=True)
        for flags in (ind.human_args(self.cfg, args, 'temp-admin'), ind.iam_args(self.cfg, args)):
            for option, value in (('--environment', 'staging'), ('--approval-ref', 'CHG-TEST'),
                                  ('--allowed-address', '10.0.0.20')):
                self.assertEqual(flags[flags.index(option)+1], value)
            self.assertIn('--on-host-direct', flags)
            self.assertNotIn('--dry-run-confirmed', flags)
        self.assertEqual(ind.apply_flags(self.cfg, args), ['--apply', '--dry-run-confirmed'])
        self.assertEqual(ind.apply_flags({'environment': 'local'}, args), ['--apply'])
        with self.assertRaises(ops.Blocked):
            ind.apply_flags(self.cfg, self.args('initialize'))

    def test_iam_cli_parses_on_host_and_preserves_policy(self):
        p = argparse.ArgumentParser()
        iam_target.add_arguments(p)
        args = p.parse_args(['--environment', 'production', '--on-host-direct', '--approval-ref', 'CHG-TEST',
                              '--allowed-address', '10.0.0.20', '--target-master-id', MASTER])
        args.base_url = self.cfg['direct_origin']
        args.issuer_origin = self.cfg['issuer_origin']
        args.ca_file = self.cfg['ca_file']
        self.addCleanup(setattr, iam_target, '_active', iam_target._active)
        with patch.object(iam_target.Policy, 'resolve'):
            iam_target.configure(args, 'verify')
            self.assertTrue(iam_target._active.on_host_direct)
            self.assertEqual(iam_target._active.environment, 'production')
            self.assertEqual(iam_target.expected_master_id(), MASTER)
        args.environment = 'local'
        with self.assertRaises(iam_target.Blocked):
            iam_target.configure(args, 'verify')

    def test_remote_verify_exact_id_and_linux(self):
        with patch.object(ops, 'load_config', return_value=self.cfg), patch.object(ops, 'verify_docker') as verify, \
             patch.object(ops, 'verify_http'):
            base = ['verify', '--environment', 'staging', '--config', 'external']
            self.assertEqual(ops.main(base + ['--dry-run']), 0)
            self.assertEqual(ops.main(base), 2)
            self.assertEqual(ops.main(base + ['--container-id', KC]), 0)
            verify.assert_called_once_with(self.cfg, KC)

    def test_exact_docker_id_and_local_socket(self):
        labels = {'com.docker.compose.project': self.cfg['compose_project'], 'com.docker.compose.service': 'keycloak'}
        ports = {'8443/tcp': [{'HostIp': '127.0.0.1', 'HostPort': '8443'}]}
        with patch.object(ops, 'docker', side_effect=[json.dumps({'Host': 'unix:///var/run/docker.sock'}), KC,
                          '\n'.join(('running', 'healthy', ops.IMAGE, json.dumps(ports), json.dumps(labels)))]) as docker:
            ops.verify_docker(self.cfg, KC)
            self.assertIn('--no-trunc', docker.call_args_list[1].args)
        for host in ('ssh://server', 'npipe:////./pipe/docker_engine', 'tcp://localhost:2375'):
            with patch.object(ops, 'docker', return_value=json.dumps({'Host': host})), self.assertRaises(ops.Blocked):
                life.context(self.cfg)
        with patch.object(ops, 'docker', side_effect=['{"Host":"unix:///var/run/docker.sock"}', PG]), self.assertRaises(ops.Failed):
            ops.verify_docker(self.cfg, KC)

    def test_remote_finalization_requires_review(self):
        expected = {key: str(UUID(int=i+1)) for i, key in enumerate(sorted({'master', 'human', 'realm', 'client', 'service'} | ind.SCOPES))}
        args = ['--environment', 'staging', '--config', 'external', '--container-id', KC,
                '--postgres-container-id', PG, '--env-file', str(self.path / 'final.env'),
                '--expected-ids', 'external', '--bootstrap-user', 'temp-admin']
        with patch.object(ops, 'load_config', return_value=self.cfg), patch.object(final, 'expected_inventory', return_value=expected), \
             patch.object(final, 'qualify', return_value=0) as qualify:
            self.assertEqual(final.main(args + ['--dry-run']), 0)
            self.assertEqual(final.main(args + ['--confirm', self.cfg['compose_project']]), 2)
            qualify.assert_not_called()
            self.assertEqual(final.main(args + ['--confirm', self.cfg['compose_project'], '--dry-run-confirmed']), 0)
            self.assertEqual(qualify.call_args.args[1].master_id, expected['master'])

    def test_incomplete_remote_recovery_and_reset_blocked(self):
        for op in ('backup', 'restore', 'upgrade', 'rollback', 'reset'):
            self.assertEqual(ops.main([op, '--environment', 'staging', '--config', 'external', '--dry-run']), 2)
        with self.assertRaises(ops.Blocked):
            recovery.execute(self.cfg, argparse.Namespace())

    def test_docker_database_requires_internal_network(self):
        project = self.cfg['compose_project']
        mount = [{'Type': 'volume', 'Name': project + '-pgdata',
                  'Destination': '/var/lib/postgresql/data', 'RW': True}]
        first = '\n'.join((PG, '/' + project + '-postgres', 'postgres:15', 'running',
                           json.dumps(mount), json.dumps({project + '-pg-net': {}}), '{}'))
        for internal in (True, False):
            responses = [first, json.dumps({'Driver': 'bridge', 'Scope': 'local', 'Internal': internal}),
                         '"local"\nnull', PG, json.dumps({PG: {}})]
            with patch.object(life, 'context'), patch.object(ops, 'docker', side_effect=responses):
                if internal:
                    life.pg_guard(self.cfg, PG)
                else:
                    with self.assertRaises(ops.Blocked):
                        life.pg_guard(self.cfg, PG)

    def test_remote_compose_alias_and_no_automatic_pull(self):
        project = self.cfg['compose_project']
        env = {'KC_DB': 'postgres', 'KC_HTTP_ENABLED': 'false', 'KC_HOSTNAME_STRICT': 'true',
               'KC_HOSTNAME': self.cfg['issuer_origin'], 'KC_DB_URL_DATABASE': 'keycloakdb',
               'KC_DB_USERNAME': 'keycloak_user', 'KC_DB_SCHEMA': 'public',
               'KC_DB_URL_HOST': project + '-postgres', 'KC_DB_URL_PORT': '5432',
               'KC_DB_PASSWORD': 'fixture', 'KC_HOSTNAME_ADMIN': 'https://admin.example.invalid',
               'KC_PROXY_HEADERS': 'xforwarded', 'KC_PROXY_TRUSTED_ADDRESSES': '10.0.0.20'}
        kc = {'image': ops.IMAGE, 'command': ['start'], 'environment': env,
              'networks': {'private-iam': {'aliases': ['direct.example.invalid']}},
              'ports': [{'host_ip': '127.0.0.1', 'target': 8443, 'published': '8443'}],
              'volumes': [{'read_only': True, 'type': 'bind', 'source': '/private/' + ext,
                           'target': '/opt/keycloak/conf/kci-server.' + ext} for ext in ('crt', 'key')]}
        pg = {'image': 'postgres:15', 'environment': {'PGHOST': env['KC_DB_URL_HOST'], 'PGPORT': '5432',
              'PGDATABASE': 'keycloakdb', 'PGUSER': 'keycloak_user', 'PGPASSWORD': 'fixture'}}
        model = {'name': project, 'services': {'keycloak': kc, 'postgres-ready': pg},
                 'networks': {'shared-postgres': {'external': True, 'name': project + '-pg-net'},
                              'private-iam': {'external': True, 'name': project + '-iam-net'}}}
        envfile = Mock()
        envfile.stat.return_value = Mock(st_uid=1000, st_mode=0o600)
        with patch.object(life.os, 'geteuid', return_value=1000, create=True), patch.object(life, 'context'), \
             patch.object(life.subprocess, 'run') as command, patch.object(life.ssl, 'SSLContext'), \
             patch.object(ops, 'http_reader'), patch.object(life, 'run') as mutate:
            def response():
                command.return_value = Mock(returncode=0, stdout=json.dumps(model))
            response()
            with patch.object(ops, 'docker', side_effect=['id', 'id', 'present', 'present']):
                life.prepare(self.cfg, envfile)
            with patch.object(ops, 'docker', side_effect=['id', 'id', '']):
                with self.assertRaises(ops.Blocked):
                    life.prepare(self.cfg, envfile)
            kc['networks']['private-iam']['aliases'] = ['issuer.example.invalid']
            response()
            with self.assertRaises(ops.Blocked):
                life.prepare(self.cfg, envfile)
            mutate.assert_not_called()

    def test_exact_proxy_source_and_separate_admin(self):
        values = dict(KC_HOSTNAME_ADMIN='https://admin.example.invalid',
                      KC_PROXY_HEADERS='xforwarded', KC_PROXY_TRUSTED_ADDRESSES='10.0.0.20/32,127.0.0.1')
        life.remote_proxy_guard(self.cfg, values)
        for change in ({'KC_HOSTNAME_ADMIN': self.cfg['issuer_origin'] + ':443'},
                       {'KC_PROXY_HEADERS': 'forwarded'}, {'KC_PROXY_TRUSTED_ADDRESSES': '0.0.0.0/0'},
                       {'KC_PROXY_TRUSTED_ADDRESSES': '10.0.0.0/24'}, {'KC_PROXY_TRUSTED_ADDRESSES': '8.8.8.8'}):
            with self.subTest(change=change), self.assertRaises(ops.Blocked):
                life.remote_proxy_guard(self.cfg, {**values, **change})


if __name__ == '__main__':
    unittest.main()
