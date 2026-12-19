"""Offline KCI07-02 lifecycle checks. No Docker or live IAM access."""
import argparse
import contextlib
import io
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch, Mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import keycloak_ops as ops
import keycloak_lifecycle as life

PROJECT = 'sixpay-keycloak-kci07-lifecycle'
KC = 'a' * 64
PG = 'b' * 64


class LifecycleTests(unittest.TestCase):
    def setUp(self):
        self.cfg = {'environment': 'local', 'compose_project': PROJECT,
                    'docker_context': 'desktop-linux',
                    'direct_origin': 'https://iam.test:18643',
                    'issuer_origin': 'https://iam.test:18443'}
        self.env = {'KC_DB': 'postgres', 'KC_HTTP_ENABLED': 'false', 'KC_HOSTNAME_STRICT': 'true',
                    'KC_HOSTNAME': self.cfg['issuer_origin'], 'KC_DB_URL_DATABASE': 'keycloakdb',
                    'KC_DB_USERNAME': 'keycloak_user', 'KC_DB_SCHEMA': 'public',
                    'KC_DB_URL_HOST': PROJECT + '-postgres', 'KC_DB_URL_PORT': '5432'}

    def args(self, operation='start', **kw):
        data = dict(operation=operation, dry_run=False, env_file=None, container_id=KC,
                    postgres_container_id=PG, confirm=PROJECT)
        data.update(kw)
        return argparse.Namespace(**data)

    def test_protected_lab(self):
        for project in ('sixpay-keycloak-kci06', 'sixpay-keycloak-kci04g', 'sixpay-keycloak-kci07'):
            with self.subTest(project=project), self.assertRaises(ops.Blocked):
                life.guard({**self.cfg, 'compose_project': project})

    def test_remote_profiles_blocked(self):
        for env in ('staging', 'production'):
            with self.subTest(env=env), self.assertRaises(ops.Blocked):
                life.guard({**self.cfg, 'environment': env})

    def test_protected_ports(self):
        for port in (443, 8643, 9444):
            with self.subTest(port=port), self.assertRaises(ops.Blocked):
                life.guard({**self.cfg, 'direct_origin': 'https://iam.test:' + str(port)})

    def test_dry_run_offline(self):
        with patch.object(life, 'pg_guard') as pg, patch.object(life, 'target') as target, patch.object(life, 'run') as run:
            self.assertEqual(life.execute(self.cfg, self.args(dry_run=True)), 0)
            pg.assert_not_called(); target.assert_not_called(); run.assert_not_called()

    def test_confirmation_and_ids_required(self):
        with patch.object(life, 'pg_guard') as pg:
            for changes in ({'confirm': None}, {'container_id': 'a'*12}, {'postgres_container_id': 'b'*12}):
                with self.subTest(changes=changes), self.assertRaises(ops.Blocked):
                    life.execute(self.cfg, self.args(**changes))
            pg.assert_not_called()

    def test_runtime_rejects_bootstrap_presence_even_empty(self):
        life.runtime_guard(self.cfg, self.env)
        with self.assertRaises(ops.Blocked):
            life.runtime_guard(self.cfg, {**self.env, 'KC_BOOTSTRAP_ADMIN_USERNAME': ''})

    def test_prepare_accepts_complete_pair_only(self):
        life.runtime_guard(self.cfg, {**self.env, 'KC_BOOTSTRAP_ADMIN_USERNAME': 'user',
                                     'KC_BOOTSTRAP_ADMIN_PASSWORD': 'secret'}, preparing=True)
        with self.assertRaises(ops.Blocked):
            life.runtime_guard(self.cfg, {**self.env, 'KC_BOOTSTRAP_ADMIN_USERNAME': 'user'}, preparing=True)

    def test_wrong_pg_host(self):
        with self.assertRaises(ops.Blocked):
            life.runtime_guard(self.cfg, {**self.env, 'KC_DB_URL_HOST': 'postgres-kci06'})

    def pg_outputs(self, volume=None, peers=None, ports=None, users=None):
        volume = volume or PROJECT + '-pgdata'
        mount = [{'Type':'volume','Name':volume,'Destination':'/var/lib/postgresql/data','RW':True}]
        return ['\n'.join([PG, '/' + PROJECT + '-postgres', 'postgres:15', 'running', json.dumps(mount),
                           json.dumps({PROJECT + '-pg-net': {}}), json.dumps(ports)]),
                '"local"\nnull', PG if users is None else users,
                json.dumps({PG: {}} if peers is None else peers)]

    def test_pg_identity_and_volume(self):
        with patch.object(life, 'context'), patch.object(ops, 'docker', side_effect=self.pg_outputs()):
            life.pg_guard(self.cfg, PG)
        with patch.object(life, 'context'), patch.object(ops, 'docker', side_effect=self.pg_outputs(volume='sixpay-kci06-pgdata')):
            with self.assertRaises(ops.Blocked): life.pg_guard(self.cfg, PG)

    def test_pg_shared_peer_and_volume_blocked(self):
        for outputs in (self.pg_outputs(peers={PG:{}, 'c'*64:{}}), self.pg_outputs(users=PG+'\n'+'c'*64),
                        self.pg_outputs(ports={'5432/tcp':[{'HostIp':'0.0.0.0'}]})):
            with patch.object(life, 'context'), patch.object(ops, 'docker', side_effect=outputs):
                with self.assertRaises(ops.Blocked): life.pg_guard(self.cfg, PG)

    def target_outputs(self, state='exited', ports=None, env=None):
        labels={'com.docker.compose.project':PROJECT, 'com.docker.compose.service':'keycloak'}
        ports=ports or {'8443/tcp':[{'HostIp':'127.0.0.1','HostPort':'18643'}]}
        mounts=[{'Type':'bind','RW':False,'Destination':'/opt/keycloak/conf/kci-server.'+x} for x in ('crt','key')]
        networks={PROJECT+x:{} for x in ('_default','-pg-net','-iam-net')}
        env=self.env if env is None else env
        return [KC, '\n'.join([KC,state,'healthy' if state=='running' else 'unhealthy',ops.IMAGE,
                     json.dumps(labels),json.dumps(ports),'["start"]',PROJECT+'_default','false',
                     json.dumps(mounts),json.dumps(networks),json.dumps([k+'='+v for k,v in env.items()])])]

    def test_stopped_target_uses_configured_ports(self):
        with patch.object(life,'context'), patch.object(ops,'docker',side_effect=self.target_outputs()):
            self.assertEqual(life.target(self.cfg, KC),('exited','unhealthy'))

    def test_duplicate_container_and_public_binding_blocked(self):
        for outputs in ([KC+'\n'+'c'*64],self.target_outputs(ports={'8443/tcp':[{'HostIp':'0.0.0.0','HostPort':'18643'}]})):
            with patch.object(life,'context'), patch.object(ops,'docker',side_effect=outputs):
                with self.assertRaises(ops.Blocked): life.target(self.cfg, KC)

    def execute_mock(self, op, state, failure=None):
        with patch.object(life,'pg_guard'), patch.object(life,'target',side_effect=[state,('running','healthy')]), \
             patch.object(life,'run') as run, patch.object(life,'wait') as wait, \
             patch.object(ops,'http_reader'), patch.object(ops,'verify_docker'), \
             patch.object(ops,'verify_http',side_effect=failure) as verify:
            result=life.execute(self.cfg,self.args(op))
            return result,run.call_args,wait.call_args,verify.call_count

    def test_start_and_restart_exact_id(self):
        for op,state,command in [('start',('exited','unhealthy'),['start',KC]),
                                 ('restart',('running','healthy'),['restart','--time','60',KC])]:
            result, call, wait, count = self.execute_mock(op,state)
            self.assertEqual(result,0); self.assertEqual(call.args[2],command)
            self.assertEqual(count,1)

    def test_start_running_no_mutation(self):
        result, call, wait, count = self.execute_mock('start',('running','healthy'))
        self.assertEqual(result,0); self.assertIsNone(call); self.assertEqual(count,1)

    def test_stop_and_already_stopped(self):
        result, call, wait, count = self.execute_mock('stop',('running','healthy'))
        self.assertEqual(call.args[2],['stop','--time','60',KC]); self.assertEqual(count,0)
        self.assertTrue(wait.kwargs['stopped'])
        result, call, wait, count = self.execute_mock('stop',('exited','unhealthy'))
        self.assertIsNone(call); self.assertIsNone(wait); self.assertEqual(count,0)

    def test_created_target_rejected(self):
        with self.assertRaises(ops.Blocked): self.execute_mock('start',('created','none'))

    def test_after_mutation_failure_uncertain(self):
        with self.assertRaises(life.Uncertain): self.execute_mock('restart',('running','healthy'),ops.Failed('bad'))

    def test_wait_failure_no_retry(self):
        with patch.object(life,'target',return_value=('exited','unhealthy')) as target:
            with self.assertRaises(life.Uncertain): life.wait(self.cfg,KC)
            target.assert_called_once()

    def test_run_timeout_sanitized(self):
        with patch.object(subprocess,'run',side_effect=subprocess.TimeoutExpired('secret',1)):
            with self.assertRaises(life.Uncertain) as err: life.run(self.cfg,'start',['start',KC])
            self.assertNotIn('secret',str(err.exception))

    def test_run_strips_endpoint_and_compose_overrides(self):
        with patch.dict(os.environ,{'DOCKER_HOST':'tcp://wrong','COMPOSE_PROJECT_NAME':'wrong','KC_DB_PASSWORD':'secret','DOCKER_CONFIG':'/config'}), \
             patch.object(subprocess,'run',return_value=Mock(returncode=0,stdout='')) as run:
            life.run(self.cfg,'start',['start',KC])
            env=run.call_args.kwargs['env']
            self.assertNotIn('DOCKER_HOST',env); self.assertNotIn('COMPOSE_PROJECT_NAME',env)
            self.assertNotIn('KC_DB_PASSWORD',env); self.assertEqual(env['DOCKER_CONFIG'],'/config')
            self.assertFalse(run.call_args.kwargs['shell'])

    def test_jwks_mismatch(self):
        with patch.object(ops,'http_reader'), patch.object(ops,'verify_oidc',side_effect=[{('a','n','e')},{('b','n','e')} ]):
            with self.assertRaises(ops.Failed): ops.verify_http(self.cfg)

    def test_install_dispatch_and_dry_run(self):
        with patch.object(ops,'external_file',return_value=Path('/private/env')), patch.object(life,'pg_guard') as pg, \
             patch.object(life,'install') as install:
            self.assertEqual(life.execute(self.cfg,self.args('install',env_file='/private/env',container_id=None,dry_run=True)),0)
            pg.assert_not_called(); install.assert_not_called()
            self.assertEqual(life.execute(self.cfg,self.args('install',env_file='/private/env',container_id=None)),0)
            install.assert_called_once_with(self.cfg,Path('/private/env'))

    def compose_model(self):
        e = {**self.env, 'KC_DB_PASSWORD': 'secret-never-log'}
        return {'name': PROJECT, 'services': {'keycloak': {'image':ops.IMAGE, 'command':['start'],
                'environment':e, 'ports':[{'host_ip':'127.0.0.1','target':8443,'published':'18643'}],
                'volumes':[{'read_only':True,'type':'bind','source':'/private/'+x,
                            'target':'/opt/keycloak/conf/kci-server.'+x} for x in ('crt','key')]},
                'postgres-ready':{'image':'postgres:15','environment':{'PGHOST':e['KC_DB_URL_HOST'],
                'PGPORT':'5432','PGDATABASE':'keycloakdb','PGUSER':'keycloak_user','PGPASSWORD':e['KC_DB_PASSWORD']}}},
                'networks':{'shared-postgres':{'external':True,'name':PROJECT+'-pg-net'},
                            'private-iam':{'external':True,'name':PROJECT+'-iam-net'}}}

    def test_install_real_preparation_path(self):
        model=self.compose_model()
        with patch.object(life,'context'), patch.object(subprocess,'run',return_value=Mock(returncode=0,stdout=json.dumps(model))) as compose, \
             patch.object(ops,'docker',side_effect=['id','id','present','']) as docker, \
             patch.object(ops,'external_file',side_effect=lambda x:Path(x)), patch.object(life.ssl,'SSLContext') as tls, \
             patch.object(ops,'http_reader'), patch.object(life,'run') as run, contextlib.redirect_stdout(io.StringIO()) as out:
            life.install(self.cfg,Path('/private/env'))
            args=compose.call_args.args[0]
            self.assertIn('--env-file',args); self.assertEqual(args[-3:],['config','--format','json'])
            self.assertEqual(args.count('-f'),4); tls.return_value.load_cert_chain.assert_called_once()
            run.assert_called_once_with(self.cfg,'install',['pull','postgres:15'],timeout=600)
            self.assertIn('PREPARED:',out.getvalue()); self.assertNotIn('secret-never-log',out.getvalue())

    def test_install_rejects_wrong_project_before_pull(self):
        model=self.compose_model(); model['name']='sixpay-keycloak-kci06'
        with patch.object(life,'context'), patch.object(subprocess,'run',return_value=Mock(returncode=0,stdout=json.dumps(model))), \
             patch.object(ops,'docker') as docker, patch.object(life,'run') as run:
            with self.assertRaises(ops.Blocked): life.install(self.cfg,Path('/private/env'))
            docker.assert_not_called(); run.assert_not_called()

    def test_install_rejects_probe_password_mismatch(self):
        model=self.compose_model(); model['services']['postgres-ready']['environment']['PGPASSWORD']='wrong'
        with patch.object(life,'context'), patch.object(subprocess,'run',return_value=Mock(returncode=0,stdout=json.dumps(model))), \
             patch.object(life,'run') as run:
            with self.assertRaises(ops.Blocked): life.install(self.cfg,Path('/private/env'))
            run.assert_not_called()

    def test_volume_driver_options_blocked(self):
        data=self.pg_outputs(); data[1]='"local"\n{"device":"/protected"}'
        with patch.object(life,'context'), patch.object(ops,'docker',side_effect=data):
            with self.assertRaises(ops.Blocked): life.pg_guard(self.cfg,PG)

    def test_cli_uncertain_exit(self):
        with patch.object(ops,'load_config',return_value=self.cfg), patch.object(life,'execute',side_effect=life.Uncertain('unknown')), \
             contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(ops.main(['start','--environment','local','--config','unused']),4)


if __name__=='__main__': unittest.main()
