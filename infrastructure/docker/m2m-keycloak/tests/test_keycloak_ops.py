"""Offline tests for KCI-07 entry point; no Docker daemon or live IAM."""
import contextlib
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch, MagicMock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import keycloak_ops as ops


class OpsTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.repo = self.root / 'repo'
        self.repo.mkdir()
        self.ca = self.root / 'ca.pem'
        self.ca.write_text('test only', encoding='utf-8')
        self.path = self.root / 'local.json'
        self.cfg = dict(environment='local', compose_project='sixpay-keycloak-test',
                        docker_context='desktop-linux', direct_origin='https://iam.test:8643',
                        issuer_origin='https://iam.test', ca_file=str(self.ca),
                        allowed_addresses=[], approval_ref=None)

    def load(self, **changes):
        self.path.write_text(json.dumps({**self.cfg, **changes}), encoding='utf-8')
        with patch.object(ops.ssl, 'create_default_context'):
            return ops.load_config(str(self.path), self.cfg['environment'], self.repo)

    def test_valid_local_configuration(self):
        self.assertEqual(self.load(), self.cfg)

    def test_wrong_environment(self):
        with self.assertRaises(ops.Blocked):
            self.load(environment='production')

    def test_reject_unknown_secret_field(self):
        with self.assertRaises(ops.Blocked):
            self.load(password='not-a-real-secret')

    def test_duplicate_fields(self):
        self.path.write_text('{"environment":"local","environment":"production"}', encoding='utf-8')
        with self.assertRaises(ops.Blocked):
            ops.load_config(str(self.path), 'local', self.repo)

    def test_config_inside_repo(self):
        inside = self.repo / 'private.json'
        inside.write_text('{}', encoding='utf-8')
        with self.assertRaises(ops.Blocked):
            ops.load_config(str(inside), 'local', self.repo)

    def test_relative_path_rejected(self):
        with self.assertRaises(ops.Blocked):
            ops.load_config('local.json', 'local', self.repo)

    def test_ca_inside_repo(self):
        ca = self.repo / 'ca.pem'
        ca.write_text('test', encoding='utf-8')
        with self.assertRaises(ops.Blocked):
            self.load(ca_file=str(ca))

    def test_invalid_origin(self):
        for value in ('http://iam.test:8643', 'https://iam.test', 'https://user@iam.test:8643',
                      'https://iam.test:8643/path', 'https://iam.test:0', 'https://iam.test:8643?'):
            with self.subTest(value=value), self.assertRaises(ops.Blocked):
                self.load(direct_origin=value)

    def test_local_remote_fields_rejected(self):
        with self.assertRaises(ops.Blocked):
            self.load(allowed_addresses=['10.1.2.3'], approval_ref='CHG-1')

    def test_remote_requires_private_address_and_approval(self):
        self.cfg.update(environment='staging', approval_ref='CHG-1', allowed_addresses=['10.1.2.3'],
                        direct_origin='https://direct.iam.test:8643')
        self.assertEqual(self.load()['environment'], 'staging')
        for changes in ({'approval_ref': None}, {'allowed_addresses': []}, {'allowed_addresses': ['8.8.8.8']},
                        {'allowed_addresses': ['10.0.0.0/8']}):
            with self.subTest(changes=changes), self.assertRaises((ops.Blocked, ValueError)):
                self.load(**changes)

    def invoke(self, op='verify', env='local', *extra):
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            return ops.main([op, '--environment', env, '--config', str(self.path), *extra])

    def test_dry_run_no_network_or_docker(self):
        with patch.object(ops, 'load_config', return_value=self.cfg), \
             patch.object(ops, 'verify_docker') as docker, patch.object(ops, 'verify_http') as http:
            self.assertEqual(self.invoke('verify', 'local', '--dry-run'), 0)
            docker.assert_not_called()
            http.assert_not_called()

    def test_remote_live_blocked(self):
        with patch.object(ops, 'load_config', return_value=self.cfg), \
             patch.object(ops, 'verify_docker') as docker, patch.object(ops, 'verify_http') as http:
            for env in ('staging', 'production'):
                self.assertEqual(self.invoke('verify', env), 2)
            docker.assert_not_called()
            http.assert_not_called()

    def test_mutators_blocked_before_config(self):
        with patch.object(ops, 'load_config') as load:
            for op in ops.OPERATIONS:
                if op in ('initialize', 'backup', 'restore', 'upgrade', 'reset'):
                    self.assertEqual(self.invoke(op), 2)
            self.assertEqual(self.invoke('reset', 'production'), 2)
            load.assert_not_called()

    def docker_outputs(self, health='healthy', ports=None, host='unix:///var/run/docker.sock', image=ops.IMAGE):
        if ports is None:
            ports = {'8443/tcp': [{'HostIp': '127.0.0.1', 'HostPort': '8643'}], '9000/tcp': None}
        labels = {'com.docker.compose.project': self.cfg['compose_project'], 'com.docker.compose.service': 'keycloak'}
        return [json.dumps({'Host': host}), '123456abcdef', '\n'.join(['running', health, image, json.dumps(ports), json.dumps(labels)])]

    def test_docker_healthy_target(self):
        with patch.object(ops, 'docker', side_effect=self.docker_outputs()) as call:
            ops.verify_docker(self.cfg)
            self.assertEqual(call.call_count, 3)
            self.assertNotIn('.Config.Env', str(call.call_args_list))

    def test_docker_remote_context_blocked(self):
        with patch.object(ops, 'docker', side_effect=self.docker_outputs(host='ssh://host')) as call:
            with self.assertRaises(ops.Blocked):
                ops.verify_docker(self.cfg)
            self.assertEqual(call.call_count, 1)

    def test_docker_unsafe_ports_and_health(self):
        for values in (self.docker_outputs(health='unhealthy'), self.docker_outputs(image='other'),
                       self.docker_outputs(ports={'8443/tcp': [{'HostIp': '0.0.0.0', 'HostPort': '8643'}]}),
                       self.docker_outputs(ports={'8443/tcp': [{'HostIp': '127.0.0.1', 'HostPort': '8643'}],
                                                  '9000/tcp': [{'HostIp': '127.0.0.1', 'HostPort': '9000'}]})):
            with patch.object(ops, 'docker', side_effect=values), self.assertRaises(ops.Failed):
                ops.verify_docker(self.cfg)

    def test_docker_ambiguous_container(self):
        with patch.object(ops, 'docker', side_effect=[self.docker_outputs()[0], '123456abcdef\nabcdef123456']), \
             self.assertRaises(ops.Failed):
            ops.verify_docker(self.cfg)

    def oidc_get(self, issuer=None, deny=403, keys=None):
        issuer = issuer or self.cfg['issuer_origin'] + '/realms/sixpay-m2m'
        discovery = {'issuer': issuer, 'jwks_uri': issuer + '/protocol/openid-connect/certs',
                     'token_endpoint': issuer + '/protocol/openid-connect/token'}
        keys = keys if keys is not None else [{'kty': 'RSA', 'alg': 'RS256', 'use': 'sig', 'kid': 'x', 'n': 'x', 'e': 'x'}]
        def get(path):
            if path.endswith('openid-configuration'):
                return 200, json.dumps(discovery).encode()
            if path.endswith('/certs'):
                return 200, json.dumps({'keys': keys}).encode()
            return deny, b''
        return get

    def test_oidc_and_ingress(self):
        with patch.object(ops, 'http_reader', side_effect=[self.oidc_get(), self.oidc_get()]):
            ops.verify_http(self.cfg)

    def test_wrong_issuer_missing_signing_key_or_exposed_route(self):
        for direct, public in ((self.oidc_get('https://wrong'), self.oidc_get()),
                               (self.oidc_get(keys=[]), self.oidc_get()),
                               (self.oidc_get(), self.oidc_get(deny=200))):
            with patch.object(ops, 'http_reader', side_effect=[direct, public]), self.assertRaises(ops.Failed):
                ops.verify_http(self.cfg)

    def test_error_exit_and_no_raw_exception(self):
        with patch.object(ops, 'load_config', return_value=self.cfg), \
             patch.object(ops, 'verify_docker', side_effect=RuntimeError('sensitive-example')), \
             contextlib.redirect_stderr(io.StringIO()) as err:
            self.assertEqual(ops.main(['verify','--environment','local','--config',str(self.path)]), 2)
            self.assertNotIn('sensitive-example', err.getvalue())

    def test_nonconformity_exit(self):
        with patch.object(ops, 'load_config', return_value=self.cfg), \
             patch.object(ops, 'verify_docker', side_effect=ops.Failed('not healthy')):
            self.assertEqual(self.invoke(), 3)

    def test_http_reader_delegates_to_existing_policy(self):
        fake = MagicMock()
        response = fake.make_opener.return_value.open.return_value.__enter__.return_value
        response.status = 200
        response.read.return_value = b'{}'
        with patch.dict(sys.modules, {'iam_target': fake}):
            reader = ops.http_reader(self.cfg, self.cfg['issuer_origin'])
            self.assertEqual(reader('/realms/sixpay-m2m'), (200, b'{}'))
            args = fake.configure.call_args.args[0]
            self.assertEqual(args.base_url, 'https://iam.test:443')
            self.assertEqual(args.issuer_origin, self.cfg['issuer_origin'])
            self.assertEqual(fake.configure.call_args.kwargs, {'verifier': True})
            self.assertEqual(fake.make_opener.call_args.args, ('https://iam.test:443', str(self.ca)))


if __name__ == '__main__':
    unittest.main()
