"""Offline target policy tests; no live IAM or remote network."""
import argparse
import contextlib
import ipaddress
from pathlib import Path
import socket
import ssl
import sys
import tempfile
import unittest
from unittest.mock import patch, Mock
from urllib.request import Request
from urllib.error import HTTPError

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import iam_target as t


BASE = 'https://iam-lab.example.invalid:8643'
ISSUER = 'https://iam-lab.example.invalid'
MASTER = '556cd380-0e51-4607-b51c-7c302f8170b5'


def dns(*ips, port=8643):
    return [(socket.AF_INET6 if ':' in ip else socket.AF_INET, socket.SOCK_STREAM,
             socket.IPPROTO_TCP, '', (ip, port, 0, 0) if ':' in ip else (ip, port))
            for ip in ips]


class TargetTests(unittest.TestCase):
    def setUp(self):
        self.addCleanup(setattr, t, '_active', t._active)
        t._active = None
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.ca = str(Path(self.tmp.name) / 'ca.pem')
        Path(self.ca).touch()

    def args(self, env='local', *extra, base=BASE):
        p = argparse.ArgumentParser()
        p.add_argument('--base-url', required=True)
        p.add_argument('--ca-file')
        t.add_arguments(p)
        return p.parse_args(['--base-url', base, '--ca-file', self.ca,
                             '--environment', env, '--issuer-origin', ISSUER, *extra])

    def remote_args(self, *extra, env='staging'):
        return self.args(env, '--allowed-address', '10.1.2.3', '--approval-ref', 'CHANGE-123',
                         '--target-master-id', MASTER, *extra)

    def test_legacy_defaults_remain_loopback_only(self):
        self.assertEqual(t.origin('http://localhost:8181/'), 'http://localhost:8181')
        self.assertEqual(t.origin('https://[::1]:8543'), 'https://[::1]:8543')
        with self.assertRaises(t.Blocked):
            t.origin(BASE)

    def test_invalid_origins(self):
        for value in ('https://localhost', 'https://localhost:0', 'https://localhost:99999',
                      'https://user@localhost:8543', 'https://localhost:8543/path',
                      'https://localhost:8543?', 'https://localhost:8543#',
                      'https://localhost:8543\\evil', 'https://localhost:8543\n',
                      'https://[::1]:8543/', 'https://localhost:8543//'):
            if value == 'https://[::1]:8543/':
                self.assertEqual(t.origin(value), value.rstrip('/'))
            else:
                with self.subTest(value=value), self.assertRaises(t.Blocked):
                    t.origin(value)

    def test_local_fqdn_and_distinct_issuer(self):
        with patch.object(t.socket, 'getaddrinfo', return_value=dns('127.0.0.1', '::1')):
            t.configure(self.args(), 'dry-run')
        self.assertEqual(t.origin(BASE), BASE)
        self.assertEqual(t.issuer_for(BASE, 'sixpay-m2m'), ISSUER + '/realms/sixpay-m2m')
        with self.assertRaises(t.Blocked):
            t.origin('https://localhost:8543')

    def test_mixed_local_dns_fails_before_credentials(self):
        with patch.object(t.socket, 'getaddrinfo', return_value=dns('127.0.0.1', '10.0.0.9')):
            with self.assertRaises(t.Blocked):
                t.configure(self.args(), 'dry-run')
        self.assertFalse(t.explicit())

    def test_public_remote_ip_and_cidr_rejected(self):
        for ip in ('8.8.8.8', '10.0.0.0/8', '127.0.0.1', '169.254.1.2', '::ffff:10.1.2.3'):
            with self.subTest(ip=ip), self.assertRaises(t.Blocked):
                t.configure(self.args('staging', '--allowed-address', ip, '--approval-ref', 'C-1',
                                      '--target-master-id', MASTER), 'verify')

    def test_cleartext_explicit_profiles_rejected(self):
        for env in ('local', 'staging', 'production'):
            with self.subTest(env=env), self.assertRaises(t.Blocked):
                t.configure(self.args(env, base='http://localhost:8643'), 'verify')

    def test_remote_requires_approval_and_master(self):
        for options in (('--allowed-address', '10.1.2.3'),
                        ('--allowed-address', '10.1.2.3', '--approval-ref', 'C-1')):
            with self.assertRaises(t.Blocked):
                t.configure(self.args('staging', *options), 'dry-run')

    def test_remote_rejects_unapproved_dns(self):
        with patch.object(t.socket, 'getaddrinfo', return_value=dns('10.1.2.3', '10.1.2.4')):
            with self.assertRaises(t.Blocked):
                t.configure(self.remote_args(), 'verify')

    def test_remote_requires_prior_dry_run_attestation(self):
        with self.assertRaises(t.Blocked):
            t.configure(self.remote_args(env='production'), 'apply')

    def test_production_explicit_confirmation(self):
        args = self.remote_args('--dry-run-confirmed', env='production')
        with patch.object(t.socket, 'getaddrinfo', return_value=dns('10.1.2.3')), \
             patch('sys.stdin.isatty', return_value=True), patch('builtins.input', return_value='wrong'):
            with self.assertRaises(t.Blocked):
                t.configure(args, 'apply')
        with patch.object(t.socket, 'getaddrinfo', return_value=dns('10.1.2.3')), \
             patch('sys.stdin.isatty', return_value=True), \
             patch('builtins.input', return_value='AUTHORIZE PRODUCTION ' + BASE + ' ' + MASTER + ' CHANGE-123'):
            t.configure(args, 'apply')
        self.assertEqual(t.expected_master_id(), MASTER)

    def test_numeric_socket_pinning_and_dns_recheck(self):
        with patch.object(t.socket, 'getaddrinfo', return_value=dns('127.0.0.1')):
            t.configure(self.args(), 'verify')
        fake = Mock()
        with patch.object(t.socket, 'getaddrinfo', return_value=dns('127.0.0.1')) as resolver, \
             patch.object(t.socket, 'socket', return_value=fake):
            self.assertIs(t._active.connect(('iam-lab.example.invalid', 8643), 10), fake)
            fake.connect.assert_called_once_with(('127.0.0.1', 8643))
            self.assertEqual(resolver.call_count, 1)
        with patch.object(t.socket, 'getaddrinfo', return_value=dns('10.0.0.2')), \
             patch.object(t.socket, 'socket') as sock:
            with self.assertRaises(t.Blocked):
                t._active.connect(('iam-lab.example.invalid', 8643), 10)
            sock.assert_not_called()

    def test_remote_numeric_socket_pinning(self):
        with patch.object(t.socket, 'getaddrinfo', return_value=dns('10.1.2.3')):
            t.configure(self.remote_args(), 'verify')
            with patch.object(t.socket, 'socket') as sock:
                t._active.connect(('iam-lab.example.invalid', 8643), 10)
                sock.return_value.connect.assert_called_once_with(('10.1.2.3', 8643))
        with self.assertRaises(t.Blocked):
            t._active.connect(('other.example.invalid', 8643), 10)

    def test_legacy_dns_rebinding_rejected(self):
        policy = t.selected_policy('http://localhost:8181', None)
        with patch.object(t.socket, 'getaddrinfo', return_value=dns('10.0.0.2', port=8181)):
            with self.assertRaises(t.Blocked):
                policy.resolve()

    def test_opener_rejects_other_origin_and_redirects(self):
        opener = t.make_opener('https://localhost:8543')
        with self.assertRaises(t.Blocked):
            opener.open(Request('https://127.0.0.1:8543/'))
        redirect = t.NoRedirect()
        self.assertIsNone(redirect.redirect_request(None, None, 302, '', {}, 'https://other.invalid'))

    def test_opener_tls_verification_required(self):
        bad = ssl._create_unverified_context()
        with patch.object(t.ssl, 'create_default_context', return_value=bad):
            with self.assertRaises(t.Blocked):
                t.make_opener('https://localhost:8543')

    def test_legacy_no_proxy(self):
        with patch.dict('os.environ', {'HTTPS_PROXY': 'http://other.invalid:3128'}):
            opener = t.make_opener('https://localhost:8543')
            from urllib.request import ProxyHandler
            self.assertFalse(any(isinstance(h, ProxyHandler) and h.proxies for h in opener.handlers))


if __name__ == '__main__':
    unittest.main()
