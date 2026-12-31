"""HTTPS/OAuth2/status tests for the same callback server; temporary data only."""
import base64
import json
import os
import pathlib
import socket
import ssl
import subprocess
import sys
import tempfile
import time
import unittest
import uuid
from types import SimpleNamespace
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

from sixpay_callback_mock import signature
from tresorpay_status_mock import TresorPayStatusMock

SCRIPT = pathlib.Path(__file__).with_name('sixpay_callback_mock.py')


class StatusMockTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.temp.cleanup)
        root = pathlib.Path(cls.temp.name)
        cls.fixture = root / 'fixtures.json'
        cls.fixture.write_text('{}', encoding='utf-8')
        cert, key = root / 'mock.crt', root / 'mock.key'
        config = root / 'mock-openssl.cnf'
        config.write_text(
            '[req]\nprompt = no\ndistinguished_name = dn\nx509_extensions = server_ext\n'
            '[dn]\nCN = localhost\n'
            '[server_ext]\nsubjectAltName = DNS:localhost,IP:127.0.0.1\n'
            'basicConstraints = critical,CA:FALSE\n'
            'keyUsage = critical,digitalSignature,keyEncipherment\n'
            'extendedKeyUsage = serverAuth\n',
            encoding='ascii'
        )
        result = subprocess.run(
            ['openssl', 'req', '-x509', '-newkey', 'rsa:2048', '-nodes',
             '-days', '1', '-config', str(config),
             '-keyout', str(key), '-out', str(cert)],
            capture_output=True, text=True, errors='replace'
        )
        if result.returncode != 0:
            raise RuntimeError(
                f'OpenSSL certificate generation failed (exit {result.returncode}): '
                f'{result.stderr.strip() or result.stdout.strip()}'
            )
        cls.context = ssl.create_default_context(cafile=str(cert))
        with socket.socket() as sock:
            sock.bind(('127.0.0.1', 0))
            cls.port = sock.getsockname()[1]
        cls.env = os.environ.copy()
        cls.env.update(SIXPAY_MOCK_HMAC_SECRET='test-only-callback-secret',
                       SIXPAY_MOCK_ADMIN_TOKEN='test-only-admin-token',
                       TRESORPAY_STATUS_OAUTH2_CLIENT_ID='test-client',
                       TRESORPAY_STATUS_OAUTH2_CLIENT_SECRET='test-only-oauth-secret')
        cls.proc = subprocess.Popen([sys.executable, str(SCRIPT), '--port', str(cls.port),
                                     '--db', str(root / 'callback.sqlite3'),
                                     '--status-fixtures', str(cls.fixture),
                                     '--tls-cert', str(cert), '--tls-key', str(key)],
                                    env=cls.env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        cls.addClassCleanup(cls.stop_server)
        for _ in range(60):
            try:
                if cls.request('/__mock/diagnostics', headers={'X-Mock-Admin-Token': 'test-only-admin-token'})[0] == 200:
                    break
            except (URLError, OSError):
                time.sleep(0.1)
        else:
            raise RuntimeError('HTTPS mock did not start')

    @classmethod
    def stop_server(cls):
        if cls.proc.poll() is None:
            cls.proc.terminate()
            try:
                cls.proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                cls.proc.kill()
                cls.proc.wait(timeout=5)

    @classmethod
    def request(cls, path, method='GET', body=None, headers=None, context=None):
        req = Request(f'https://localhost:{cls.port}{path}', data=body, method=method, headers=headers or {})
        try:
            resp = urlopen(req, context=context or cls.context, timeout=4)
        except HTTPError as exc:
            resp = exc
        with resp:
            raw = resp.read()
            return resp.status, json.loads(raw) if raw else None

    def setUp(self):
        self.payload = {'reference': 'PAY-QUAL-001', 'transaction_id': 'TP-QUAL-001',
                        'status': 'COMPLETED', 'payment_method': 'BANK_TRANSFER',
                        'operator_reference': 'BANK-QUAL-001', 'debit_effectue': True,
                        'quittance_disponible': True, 'updated_at': '2026-12-31T00:00:00Z',
                        'failure_reason': None}
        self.write_fixtures({'PAY-QUAL-001': {'http_status': 200, 'body': self.payload}})
        self.token = self.obtain_token()[1]['access_token']

    def write_fixtures(self, value):
        tmp = self.fixture.with_suffix('.tmp')
        tmp.write_text(json.dumps(value), encoding='utf-8')
        tmp.replace(self.fixture)

    def obtain_token(self, secret='test-only-oauth-secret', grant='client_credentials'):
        basic = base64.b64encode(f'test-client:{secret}'.encode()).decode()
        return self.request('/oauth2/token', 'POST', f'grant_type={grant}'.encode(),
                            {'Authorization': 'Basic ' + basic,
                             'Content-Type': 'application/x-www-form-urlencoded'})

    def lookup(self, reference='PAY-QUAL-001', token=None):
        return self.request(f'/api/v1/payments/{reference}/status',
                            headers={'Authorization': 'Bearer ' + (self.token if token is None else token)})

    def test_completed_fixture_and_unknown_reference(self):
        self.assertEqual(self.lookup(), (200, self.payload))
        self.assertEqual(self.lookup('PAY-UNKNOWN')[0], 404)

    def test_non_completed_fixture_is_not_upgraded(self):
        self.payload.update(status='PENDING', debit_effectue=False, quittance_disponible=False)
        self.write_fixtures({'PAY-QUAL-001': {'http_status': 200, 'body': self.payload}})
        self.assertEqual(self.lookup(), (200, self.payload))

    def test_partner_error_scenarios_and_recovery(self):
        for code in (403, 404, 429, 500, 503):
            with self.subTest(code=code):
                self.write_fixtures({'PAY-QUAL-001': {'http_status': code}})
                self.assertEqual(self.lookup()[0], code)
        self.write_fixtures({'PAY-QUAL-001': {'http_status': 200, 'body': self.payload}})
        self.assertEqual(self.lookup(), (200, self.payload))

    def test_bad_fixture_never_returns_completed(self):
        self.payload['reference'] = 'OTHER'
        self.write_fixtures({'PAY-QUAL-001': {'http_status': 200, 'body': self.payload}})
        self.assertEqual(self.lookup()[0], 500)
        self.fixture.write_text('broken JSON', encoding='utf-8')
        self.assertEqual(self.lookup()[0], 500)

    def test_oauth_client_credentials_and_bearer_required(self):
        code, result = self.obtain_token()
        self.assertEqual(code, 200)
        self.assertEqual(result['token_type'], 'Bearer')
        self.assertGreater(result['expires_in'], 0)
        self.assertEqual(self.obtain_token(secret='invalid')[0], 401)
        self.assertEqual(self.obtain_token(grant='password')[0], 400)
        self.assertEqual(self.lookup(token='invalid')[0], 401)
        self.assertEqual(self.request('/api/v1/payments/PAY-QUAL-001/status')[0], 401)

    def test_expired_token_is_rejected(self):
        mock = TresorPayStatusMock(self.fixture, 'client', 'secret')
        mock.tokens['expired'] = time.monotonic() - 1
        handler = SimpleNamespace(headers={'Authorization': 'Bearer expired'})
        self.assertFalse(mock.authorized(handler))

    def test_untrusted_certificate_is_rejected(self):
        with self.assertRaises(URLError):
            self.request('/__mock/diagnostics', context=ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT))

    def test_status_mode_requires_tls(self):
        result = subprocess.run([sys.executable, str(SCRIPT), '--status-fixtures', str(self.fixture)],
                                env=self.env, capture_output=True, text=True)
        self.assertEqual(result.returncode, 2)
        self.assertIn('requires HTTPS', result.stderr)

    def test_existing_callback_remains_available_over_https(self):
        event_id, correlation_id = str(uuid.uuid4()), str(uuid.uuid4())
        event = dict(schemaVersion='1.0', eventId=event_id, eventType='CUT_CREDITED',
                     occurredAt='2026-12-31T00:00:00Z', correlationId=correlation_id,
                     paymentId=str(uuid.uuid4()), paymentReference='PAY-QUAL-001',
                     paymentVersion=1, data={'bankPostingReference': 'TEST/001',
                     'immediateResult': 'POSTED_PENDING_TFJ', 'tfjFinality': False})
        raw = json.dumps(event).encode()
        ts = str(int(time.time()))
        headers = {'X-Correlation-ID': correlation_id, 'X-Webhook-Event-ID': event_id,
                   'X-Webhook-Delivery-ID': str(uuid.uuid4()), 'X-Webhook-Delivery-Attempt': '1',
                   'X-SIXPAY-Signature-Key-ID': 'local-test-v1', 'X-SIXPAY-Signature-Timestamp': ts,
                   'X-SIXPAY-Signature': signature('test-only-callback-secret', ts, 'POST', '/sixpay/callback', raw)}
        self.assertEqual(self.request('/sixpay/callback', 'POST', raw, headers)[0], 204)
        self.assertEqual(self.lookup(), (200, self.payload))


if __name__ == '__main__':
    unittest.main(verbosity=2)
