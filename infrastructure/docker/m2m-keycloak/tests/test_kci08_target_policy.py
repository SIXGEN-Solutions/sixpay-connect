"""KCI08-F01: independent endpoint policies; no live network or Docker."""
import argparse
import contextlib
import io
import json
from pathlib import Path
import socket
import sys
import tempfile
import unittest
from unittest.mock import patch, Mock
from urllib.request import Request

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import iam_target as target
import keycloak_ops as ops

DIRECT = 'https://direct.example.invalid:8443'
ISSUER = 'https://issuer.example.invalid'
MASTER = '556cd380-0e51-4607-b51c-7c302f8170b5'


def answers(*ips, port):
    return [(socket.AF_INET6 if ':' in ip else socket.AF_INET,
             socket.SOCK_STREAM, socket.IPPROTO_TCP, '',
             (ip, port, 0, 0) if ':' in ip else (ip, port)) for ip in ips]


class TargetPolicyTests(unittest.TestCase):
    def setUp(self):
        self.addCleanup(setattr, target, '_active', target._active)
        target._active = None
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.repo = self.root / 'repo'
        self.repo.mkdir()
        self.ca = self.root / 'ca.pem'
        self.ca.touch()
        self.cfg = dict(environment='staging', compose_project='sixpay-keycloak-staging',
                        docker_context='default', direct_origin=DIRECT, issuer_origin=ISSUER,
                        ca_file=str(self.ca), allowed_addresses=['10.11.12.13'], approval_ref='CHG-TEST')

    def args(self, **kw):
        values = dict(environment='staging', base_url=DIRECT, issuer_origin=ISSUER,
                      ca_file=str(self.ca), allowed_address=['10.11.12.13'],
                      approval_ref='CHG-TEST', target_master_id=MASTER,
                      dry_run_confirmed=False, realm=ops.REALM,
                      client_id='sixpay-m2m-admin')
        return argparse.Namespace(**{**values, **kw})

    def resolver(self, host, port, *_):
        return answers('127.0.0.1', port=port) if host == 'direct.example.invalid' else answers('10.11.12.13', port=port)

    def test_common_offline_profile(self):
        for env in ('staging', 'production'):
            self.assertEqual({str(x) for x in target.profile_addresses(env, ['10.11.12.13'], 'CHG-TEST')}, {'10.11.12.13'})
        for ip in ('127.0.0.1', '8.8.8.8', '10.0.0.0/8', '::ffff:10.0.0.1', 'fe80::1%eth0'):
            with self.subTest(ip=ip), self.assertRaises(target.Blocked):
                target.profile_addresses('production', [ip], 'CHG-TEST')
        for env, ips, ref in [('local', ['10.0.0.1'], 'X'), ('production', [], 'X'), ('staging', ['10.0.0.1'], None), ('wrong', [], None)]:
            with self.subTest(env=env, ips=ips), self.assertRaises(target.Blocked):
                target.profile_addresses(env, ips, ref)

    def test_on_host_direct_retains_environment_and_identity(self):
        for env in ('staging', 'production'):
            with self.subTest(env=env), patch.object(target.socket, 'getaddrinfo', side_effect=self.resolver):
                target.configure(self.args(environment=env), 'verify', on_host_direct=True)
                self.assertEqual(target._active.environment, env)
                self.assertEqual(target.expected_master_id(), MASTER)
                self.assertEqual(target._active.base, DIRECT)
                self.assertEqual(target._active.resolve()[0][3][0], '127.0.0.1')
                self.assertEqual(target.issuer_for(DIRECT, ops.REALM), ISSUER + '/realms/' + ops.REALM)

    def test_direct_requires_approval_master_and_review_before_credentials(self):
        for kw in ({'approval_ref': None}, {'target_master_id': None}, {'allowed_address': []}):
            with self.subTest(kw=kw), patch.object(target.socket, 'getaddrinfo') as dns, self.assertRaises(target.Blocked):
                target.configure(self.args(**kw), 'verify', on_host_direct=True)
            dns.assert_not_called()
        with patch.object(target.socket, 'getaddrinfo') as dns, self.assertRaises(target.Blocked):
            target.configure(self.args(), 'apply', on_host_direct=True)
        dns.assert_not_called()

    def test_direct_rejects_nonloopback_and_mixed_dns(self):
        for ips in [('10.11.12.13',), ('127.0.0.1', '10.11.12.13')]:
            with self.subTest(ips=ips), patch.object(target.socket, 'getaddrinfo',
                side_effect=[answers('10.11.12.13', port=443), answers(*ips, port=8443)]), self.assertRaises(target.Blocked):
                target.configure(self.args(), 'verify', on_host_direct=True)
            self.assertFalse(target.explicit())

    def test_canonical_requires_pinned_private_dns_even_for_direct(self):
        for ips in [('127.0.0.1',), ('8.8.8.8',), ('10.11.12.13', '10.11.12.14')]:
            with self.subTest(ips=ips), patch.object(target.socket, 'getaddrinfo', return_value=answers(*ips, port=443)), self.assertRaises(target.Blocked):
                target.configure(self.args(), 'verify', on_host_direct=True)
            self.assertFalse(target.explicit())

    def test_direct_rebinding_rejected_before_socket(self):
        with patch.object(target.socket, 'getaddrinfo', side_effect=self.resolver):
            target.configure(self.args(), 'verify', on_host_direct=True)
        with patch.object(target.socket, 'getaddrinfo', return_value=answers('10.11.12.13', port=8443)), patch.object(target.socket, 'socket') as sock, self.assertRaises(target.Blocked):
            target._active.connect(('direct.example.invalid', 8443))
        sock.assert_not_called()

    def test_on_host_topology_rejects_shared_name_and_nonloopback_literal(self):
        for base in ('https://issuer.example.invalid:8443', 'https://10.11.12.13:8443'):
            with self.subTest(base=base), patch.object(target.socket, 'getaddrinfo') as dns, self.assertRaises(target.Blocked):
                target.configure(self.args(base_url=base), 'verify', on_host_direct=True)
            dns.assert_not_called()

    def test_production_confirmation_contains_real_environment(self):
        phrase = 'AUTHORIZE PRODUCTION ' + DIRECT + ' ' + MASTER + ' CHG-TEST'
        with patch.object(target.socket, 'getaddrinfo', side_effect=self.resolver), patch('sys.stdin.isatty', return_value=True), patch('builtins.input', return_value=phrase):
            target.configure(self.args(environment='production', dry_run_confirmed=True), 'apply', on_host_direct=True)
        self.assertEqual(target._active.environment, 'production')

    def test_openers_remain_bound_to_their_own_policy(self):
        with patch.object(target.socket, 'getaddrinfo', side_effect=self.resolver):
            target.configure(self.args(), 'verify', on_host_direct=True)
            # Use the real system CA context for this offline handler test only.
            target._active = target.Policy('staging', DIRECT, ISSUER, None, frozenset(), MASTER, True)
            first = target.make_opener(DIRECT)
            canonical = ISSUER + ':443'
            target._active = target.Policy('staging', canonical, ISSUER, None, frozenset(), MASTER)
            second = target.make_opener(canonical)
        for opener, own, other in ((first, DIRECT, canonical), (second, canonical, DIRECT)):
            handler = next(h for h in opener.handlers if type(h).__name__ == 'PinnedHTTPS')
            with patch.object(handler, 'do_open', return_value=Mock()) as call:
                handler.https_open(Request(own + '/test'))
                call.assert_called_once()
                with self.assertRaises(target.Blocked):
                    handler.https_open(Request(other + '/test'))

    def test_ops_reader_delegates_real_environment_and_endpoint_role(self):
        with patch.object(target.socket, 'getaddrinfo', side_effect=self.resolver), patch.object(target, 'make_opener') as opener:
            ops.http_reader(self.cfg, DIRECT)
            self.assertTrue(target._active.on_host_direct)
            self.assertEqual(target._active.environment, 'staging')
            opener.assert_called_with(DIRECT, str(self.ca))
            ops.http_reader(self.cfg, ISSUER)
            self.assertFalse(target._active.on_host_direct)
            self.assertEqual(target._active.base, ISSUER + ':443')
        with self.assertRaises(ops.Blocked):
            ops.http_reader(self.cfg, 'https://unconfigured.invalid:443')

    def test_cli_remote_live_stays_blocked_offline_plan_has_no_io(self):
        path = self.root / 'ops.json'
        path.write_text(json.dumps(self.cfg), encoding='utf-8')
        with patch.object(ops.ssl, 'create_default_context'), patch.object(target.socket, 'getaddrinfo') as dns, patch.object(ops, 'docker') as docker, contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(ops.main(['verify', '--environment', 'staging', '--config', str(path), '--dry-run']), 0)
            self.assertEqual(ops.main(['verify', '--environment', 'staging', '--config', str(path)]), 2)
        dns.assert_not_called()
        docker.assert_not_called()

    def test_ops_configuration_rejects_unusable_remote_topology(self):
        path = self.root / 'ops.json'
        for direct in ('https://issuer.example.invalid:8443', 'https://10.11.12.13:8443'):
            path.write_text(json.dumps({**self.cfg, 'direct_origin': direct}), encoding='utf-8')
            with patch.object(ops.ssl, 'create_default_context'), self.assertRaises(ops.Blocked):
                ops.load_config(str(path), 'staging', self.repo)


if __name__ == '__main__':
    unittest.main()
