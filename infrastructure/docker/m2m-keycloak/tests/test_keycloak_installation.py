"""KCI07-03 offline tests. No live Docker, PostgreSQL or IAM mutation."""
import argparse
import copy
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

PROJECT = 'sixpay-keycloak-kci07-industrial'
KC = 'a' * 64
PG = 'b' * 64
MASTER = 'ada88ade-c079-4a78-a052-320629e9a21f'
BOOT = 'a97ace5e-5871-4a80-8411-3bbec339b55b'


class IndustrialTests(unittest.TestCase):
    def setUp(self):
        # Synthetic dotenv only; real fingerprint tested with backup fixture.
        self.fingerprint_mock = patch.object(ind, 'fingerprint', wraps=ind.fingerprint)
        self.cfg = dict(environment='local', compose_project=PROJECT, docker_context='desktop-linux',
                        direct_origin='https://iam.test:18643', issuer_origin='https://iam.test:18443',
                        ca_file='/private/ca.crt')
        self.native = dict(host='pg.test', address='192.168.50.2', port=5432,
                           ca_file='/private/pg-ca.crt', approval_ref='LAB-APPROVED')
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.envfile = Path(self.tmp.name) / 'initial.env'
        self.envfile.write_text('test fixture', encoding='utf-8')
        self.finalfile = Path(self.tmp.name) / 'final.env'
        self.finalfile.write_text('test final fixture', encoding='utf-8')
        self.initial = {'services': {'keycloak': {'environment': {
            ind.BOOTSTRAP[0]: 'temporary-admin', ind.BOOTSTRAP[1]: 'test-only', 'KC_DB_PASSWORD': 'test-only-db'}}}}
        self.final = copy.deepcopy(self.initial)
        for k in ind.BOOTSTRAP:
            self.final['services']['keycloak']['environment'][k] = None

    def args(self, op='install', **kw):
        result = dict(operation=op, deploy=op == 'install', native_db_config=None, env_file='/private/env',
                      postgres_container_id=PG, container_id=None, confirm=PROJECT, dry_run=False,
                      final_env_file=None, backup_dir=None, master_id=None, bootstrap_id=None, bootstrap_user=None)
        result.update(kw)
        return argparse.Namespace(**result)

    def test_offline_dry_run(self):
        with patch.object(ops, 'external_file', return_value=Path('/private/env')), \
             patch.object(ind, 'storage_guard') as guard, patch.object(ind, 'install') as install:
            self.assertEqual(ind.execute(self.cfg, self.args(dry_run=True)), 0)
            guard.assert_not_called(); install.assert_not_called()

    def test_remote_admission_preserved(self):
        with patch.object(ind, 'load_native') as native:
            for env in ('staging', 'production'):
                with self.assertRaises(ops.Blocked):
                    ind.execute({**self.cfg, 'environment': env}, self.args(native_db_config='/private/db'))
            native.assert_not_called()

    def test_database_strategies_mutually_exclusive(self):
        with patch.object(ind, 'load_native', return_value=self.native), patch.object(ind, 'storage_guard') as guard:
            with self.assertRaises(ops.Blocked):
                ind.execute(self.cfg, self.args(native_db_config='/private/db'))
            guard.assert_not_called()

    def test_confirmation_before_docker(self):
        with patch.object(ops, 'external_file', return_value=Path('/private/env')), patch.object(ind, 'storage_guard') as guard:
            with self.assertRaises(ops.Blocked):
                ind.execute(self.cfg, self.args(confirm='other'))
            guard.assert_not_called()

    def test_install_never_adopts(self):
        with patch.object(ind, 'project_ids', return_value=[KC]), patch.object(life, 'prepare') as prepare:
            with self.assertRaises(ops.Blocked):
                ind.install(self.cfg, self.args(), self.envfile, None)
            prepare.assert_not_called()

    def test_install_blocks_before_up_on_tls_failure(self):
        with patch.object(ind, 'project_ids', return_value=[]), patch.object(life, 'prepare', return_value=([], self.initial)), \
             patch.object(ind, 'ingress_before'), patch.object(ind, 'tls_preflight', side_effect=ops.Blocked('unreadable')), \
             patch.object(life, 'run') as run:
            with self.assertRaises(ops.Blocked):
                ind.install(self.cfg, self.args(), self.envfile, None)
            run.assert_not_called()

    def test_install_blocks_nonempty_db(self):
        with patch.object(ind, 'project_ids', return_value=[]), patch.object(life, 'prepare', return_value=([], self.initial)), \
             patch.object(ind, 'ingress_before'), patch.object(ind, 'tls_preflight'), patch.object(ind, 'readiness'), \
             patch.object(ind, 'require_empty_db', side_effect=ops.Blocked('nonempty')), patch.object(life, 'run') as run:
            with self.assertRaises(ops.Blocked):
                ind.install(self.cfg, self.args(), self.envfile, None)
            run.assert_not_called()

    def test_install_uncertain_after_mutation(self):
        with patch.object(ind, 'project_ids', side_effect=[[], [], [KC]]), \
             patch.object(life, 'prepare', return_value=([], self.initial)), patch.object(ind, 'ingress_before'), \
             patch.object(ind, 'tls_preflight'), patch.object(ind, 'readiness'), patch.object(ind, 'require_empty_db'), \
             patch.object(ind, 'storage_guard'), patch.object(life, 'run') as run, \
             patch.object(life, 'target', return_value=('running', 'healthy')), patch.object(ind, 'match_runtime'), \
             patch.object(ind, 'master_verify', side_effect=ops.Failed('TLS')):
            with self.assertRaises(life.Uncertain):
                ind.install(self.cfg, self.args(), self.envfile, None)
            run.assert_called_once()
            self.assertIn('--no-recreate', run.call_args.args[2])

    def test_install_nominal(self):
        with patch.object(ind, 'project_ids', side_effect=[[], [], [KC]]), \
             patch.object(life, 'prepare', return_value=([], self.initial)), patch.object(ind, 'ingress_before'), \
             patch.object(ind, 'tls_preflight'), patch.object(ind, 'readiness'), patch.object(ind, 'require_empty_db'), \
             patch.object(ind, 'storage_guard'), patch.object(life, 'run') as run, \
             patch.object(life, 'target', return_value=('running', 'healthy')), patch.object(ind, 'match_runtime'), \
             patch.object(ind, 'master_verify') as verify:
            self.assertEqual(ind.install(self.cfg, self.args(), self.envfile, None), 0)
            run.assert_called_once(); verify.assert_called_once()

    def test_final_model_only_removes_bootstrap(self):
        ind.verify_model_pair(self.initial, self.final)
        bad = copy.deepcopy(self.final)
        bad['services']['keycloak']['environment']['KC_DB_PASSWORD'] = 'changed'
        with self.assertRaises(ops.Blocked):
            ind.verify_model_pair(self.initial, bad)
        bad = copy.deepcopy(self.final)
        bad['services']['keycloak']['environment'][ind.BOOTSTRAP[1]] = ''
        with self.assertRaises(ops.Blocked):
            ind.verify_model_pair(self.initial, bad)

    def test_native_tls_policy(self):
        e = dict(KC_DB_URL_HOST=self.native['host'], KC_DB_URL_PORT='5432', KC_DB_URL_PROPERTIES=ind.JDBC_TLS)
        ind.native_env(self.native, e)
        for change in ({'KC_DB_URL_PROPERTIES': '?sslmode=require'}, {'KC_DB_URL': 'jdbc:postgresql://other'},
                       {'KC_DB_URL_HOST': 'other.test'}, {'KC_DB_URL_PORT': '5433'}):
            with self.assertRaises(ops.Blocked):
                ind.native_env(self.native, {**e, **change})

    def test_native_config_rejects_public_ip_and_missing_approval(self):
        with tempfile.TemporaryDirectory() as tmp:
            f = Path(tmp) / 'native.json'
            ca = Path(tmp) / 'ca.pem'; ca.write_text('fixture')
            for values in ({'address': '8.8.8.8'}, {'approval_ref': ''}, {'host': '192.168.1.2'}, {'port': True}):
                f.write_text(json.dumps({**self.native, 'ca_file': str(ca), **values}))
                with self.assertRaises((ops.Blocked, ValueError)):
                    ind.load_native(str(f))
            f.write_text(json.dumps({**self.native, 'ca_file': str(ca)}))
            with patch.object(ind.ssl, 'create_default_context'):
                self.assertEqual(ind.load_native(str(f))['address'], self.native['address'])

    def test_native_network_rejects_other_peer_and_internal_bridge(self):
        net = dict(Name=PROJECT + '-pg-net', Driver='bridge', Scope='local', Internal=False, Containers={KC:{}})
        with patch.object(life, 'context'), patch.object(ops, 'docker', return_value=json.dumps(net)):
            ind.native_guard(self.cfg, self.native, KC)
        for change in ({'Internal':True}, {'Containers':{'c'*64:{}}}):
            with patch.object(life, 'context'), patch.object(ops, 'docker', return_value=json.dumps({**net, **change})):
                with self.assertRaises(ops.Blocked):
                    ind.native_guard(self.cfg, self.native, KC)

    def test_native_readiness_requires_tls_and_endpoint(self):
        with patch.object(ind, 'read', side_effect=['IAM database readiness: OK','f']):
            with self.assertRaises(ops.Blocked):
                ind.readiness(self.cfg, [], self.native)
        with patch.object(ind, 'read', side_effect=['IAM database readiness: OK','t']) as read:
            ind.readiness(self.cfg, [], self.native)
            self.assertIn('pg_stat_ssl', read.call_args.args[1][-1])
            self.assertIn(self.native['address'], read.call_args.args[1][-1])

    def test_bootstrap_username_and_required_pair(self):
        ind.require_bootstrap(self.initial, 'temporary-admin')
        with self.assertRaises(ops.Blocked):
            ind.require_bootstrap(self.initial, 'wrong')
        with self.assertRaises(ops.Blocked):
            ind.require_bootstrap(self.final)

    def test_native_start_requires_env(self):
        with patch.object(ind, 'load_native', return_value=self.native), patch.object(ind, 'storage_guard') as guard:
            with self.assertRaises(ops.Blocked):
                ind.execute(self.cfg, self.args('start', native_db_config='/private/db', postgres_container_id=None,
                                                container_id=KC, env_file=None))
            guard.assert_not_called()

    def test_backup_failed_catalog_retains_partial_only(self):
        with tempfile.TemporaryDirectory() as tmp:
            def fake(cfg, args, **kw):
                if kw.get('stdout') != ind.subprocess.DEVNULL:
                    kw['stdout'].write(b'test archive')
                    return Mock(returncode=0)
                return Mock(returncode=1)
            with patch.object(ind, 'docker_call', side_effect=fake):
                with self.assertRaises(ops.Blocked):
                    ind.backup(self.cfg, [], Path(tmp), 'pre-iam')
            files = list(Path(tmp).iterdir())
            self.assertEqual(len(files), 1)
            self.assertTrue(files[0].name.endswith('.partial'))

    def test_backup_writes_manifest_no_secret(self):
        with tempfile.TemporaryDirectory() as tmp:
            def fake(cfg, args, **kw):
                if kw.get('stdout') != ind.subprocess.DEVNULL:
                    kw['stdout'].write(b'test archive')
                return Mock(returncode=0)
            with patch.object(ind, 'docker_call', side_effect=fake):
                file = ind.backup(self.cfg, [], Path(tmp), 'pre-iam')
            meta = json.loads(file.with_suffix('.dump.json').read_text())
            self.assertEqual(meta['sha256'], ind.fingerprint(file))
            self.assertEqual(meta['restore'], 'NOT_RUN')
            self.assertEqual(meta['encryption_offsite'], 'NOT_RUN')


    def init_args(self):
        return self.args('initialize', deploy=False, container_id=KC,
                         master_id=MASTER, bootstrap_id=BOOT, bootstrap_user='temporary-admin',
                         final_env_file=str(self.finalfile), backup_dir=self.tmp.name)

    def test_initialize_nominal_and_no_secret_arguments(self):
        args = self.init_args()
        new = 'c' * 64
        inventory = ({'realm': MASTER, 'human': BOOT}, b'continuity-test')
        with patch.object(ind.sys.stdin, 'isatty', return_value=True), \
             patch.object(life, 'target', return_value=('running','healthy')), \
             patch.object(life, 'prepare', side_effect=[(['initial'], self.initial), (['final'], self.final), (['final'], self.final)]), \
             patch.object(ind, 'match_runtime'), patch.object(ind, 'tls_preflight'), \
             patch.object(ind, 'readiness'), patch.object(ind, 'check_fresh_identity'), \
             patch('builtins.input', return_value='INITIALIZE ' + PROJECT), \
             patch.object(ind, 'backup') as backup, patch.object(ind, 'child') as child, \
             patch.object(ind.getpass, 'getpass', return_value='private-test-password'), \
             patch.object(ind, 'inventory', return_value=inventory), patch.object(ind, 'storage_guard'), \
             patch.object(ind, 'project_ids', side_effect=[[KC], [new]]), \
             patch.object(life, 'run') as run, patch.object(ops, 'verify_docker'), patch.object(ops, 'verify_http'):
            self.assertEqual(ind.initialize(self.cfg, args, self.envfile, self.finalfile, Path(self.tmp.name), None), 0)
            self.assertEqual([x.args[-1] for x in backup.call_args_list], ['pre-iam','pre-retirement','post-initialization'])
            self.assertEqual(child.call_count, 6)
            self.assertIn('--retire-bootstrap', child.call_args_list[4].args[2])
            self.assertNotIn('private-test-password', str(child.call_args_list))
            self.assertIn('--force-recreate', run.call_args.args[2])
            self.assertIn('--no-deps', run.call_args.args[2])
            self.assertEqual(run.call_args.args[2][0], 'final')

    def test_initialize_script_failure_never_recreates_or_retires(self):
        args = self.init_args()
        with patch.object(ind.sys.stdin, 'isatty', return_value=True), \
             patch.object(life, 'target', return_value=('running','healthy')), \
             patch.object(life, 'prepare', side_effect=[([], self.initial), ([], self.final)]), \
             patch.object(ind, 'match_runtime'), patch.object(ind, 'tls_preflight'), \
             patch.object(ind, 'readiness'), patch.object(ind, 'check_fresh_identity'), \
             patch('builtins.input', return_value='INITIALIZE ' + PROJECT), \
             patch.object(ind, 'backup') as backup, patch.object(ind, 'child', side_effect=ops.Blocked('failure')) as child, \
             patch.object(life, 'run') as run:
            with self.assertRaises(life.Uncertain):
                ind.initialize(self.cfg, args, self.envfile, self.finalfile, Path(self.tmp.name), None)
            child.assert_called_once(); backup.assert_called_once(); run.assert_not_called()

    def test_tls_probe_no_root_and_no_server_start(self):
        with patch.object(ind, 'validate_tls_pair') as validate, patch.object(ind, 'read', return_value='') as read:
            ind.tls_preflight(self.cfg, [], self.native, self.initial)
            validate.assert_called_once()
            cmd = read.call_args.args[1]
            self.assertIn('--no-deps', cmd)
            self.assertIn('--rm', cmd)
            self.assertIn('/bin/bash', cmd)
            self.assertIn('id -u', cmd[-1])
            self.assertIn(ind.PG_CA, cmd[-1])


if __name__ == '__main__':
    unittest.main()
