"""Local-only partner status fixtures and OAuth2 Client Credentials simulation.

This helper is served by the existing callback mock; it is not a second server.
Nothing in this module contacts SIXPAY, a bank or a real partner.
"""
import base64
import binascii
import hmac
import json
import re
import secrets
import threading
import time
from datetime import datetime
from pathlib import Path
from urllib.parse import parse_qs, unquote, unquote_plus

STATUS_PATH = re.compile(r'/api/v1/payments/([^/]+)/status')
ERROR_STATUSES = {403, 404, 429, 500, 503}
REQUIRED_STRINGS = {'reference', 'transaction_id', 'status', 'payment_method', 'updated_at'}
REQUIRED_BOOLEANS = {'debit_effectue', 'quittance_disponible'}
OPTIONAL_STRINGS = {'operator_reference', 'failure_reason'}
MAX_FIXTURE_BYTES = 1024 * 1024
TOKEN_TTL_SECONDS = 300


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("duplicate fixture key")
        result[key] = value
    return result


def equal(left, right):
    return hmac.compare_digest(left.encode('utf-8'), right.encode('utf-8'))


class TresorPayStatusMock:
    def __init__(self, fixtures, client_id, client_secret):
        self.fixtures = Path(fixtures)
        self.client_id = client_id
        self.client_secret = client_secret
        self.tokens = {}
        self.lock = threading.Lock()

    def token(self, handler):
        # The Spring client uses client_secret_basic. No anonymous or static token fallback.
        if handler.headers.get_content_type() != 'application/x-www-form-urlencoded':
            return handler.reply(400, {'error': 'invalid_request'})
        try:
            size = int(handler.headers.get('Content-Length', '0'))
            if not 0 < size <= 4096:
                raise ValueError()
            form = parse_qs(handler.rfile.read(size).decode('utf-8'), strict_parsing=True)
        except (ValueError, UnicodeError):
            return handler.reply(400, {'error': 'invalid_request'})
        if form.get('grant_type') != ['client_credentials']:
            return handler.reply(400, {'error': 'unsupported_grant_type'})
        try:
            scheme, encoded = handler.headers.get('Authorization', '').split(' ', 1)
            if scheme.lower() != 'basic':
                raise ValueError()
            client_id, client_secret = base64.b64decode(encoded, validate=True).decode('utf-8').split(':', 1)
            if not (equal(unquote_plus(client_id), self.client_id)
                    and equal(unquote_plus(client_secret), self.client_secret)):
                raise ValueError()
        except (ValueError, UnicodeError, binascii.Error):
            return handler.reply(401, {'error': 'invalid_client'}, {'WWW-Authenticate': 'Basic realm="tresorpay-mock"'})
        now = time.monotonic()
        with self.lock:
            self.tokens = {token: expiry for token, expiry in self.tokens.items() if expiry > now}
            if len(self.tokens) >= 128:
                return handler.reply(503, {'error': 'temporarily_unavailable'})
            token = secrets.token_urlsafe(32)
            self.tokens[token] = now + TOKEN_TTL_SECONDS
        return handler.reply(200, {'access_token': token, 'token_type': 'Bearer', 'expires_in': TOKEN_TTL_SECONDS},
                             {'Pragma': 'no-cache'})

    def authorized(self, handler):
        scheme, _, token = handler.headers.get('Authorization', '').partition(' ')
        if scheme.lower() != 'bearer' or not token:
            return False
        with self.lock:
            return self.tokens.get(token, 0) > time.monotonic()

    def status(self, handler, encoded_reference):
        if not self.authorized(handler):
            return handler.reply(401, {'error': 'invalid_token'}, {'WWW-Authenticate': 'Bearer'})
        try:
            reference = unquote(encoded_reference, errors='strict')
            if not 1 <= len(reference) <= 100 or not reference.strip():
                return handler.reply(404)
            with self.fixtures.open('rb') as stream:
                raw = stream.read(MAX_FIXTURE_BYTES + 1)
            if len(raw) > MAX_FIXTURE_BYTES:
                raise ValueError()
            fixtures = json.loads(raw, object_pairs_hook=unique_object)
            if not isinstance(fixtures, dict):
                raise ValueError()
            if reference not in fixtures:
                return handler.reply(404)
            entry = fixtures[reference]
            if not isinstance(entry, dict):
                raise ValueError()
            code = entry.get('http_status')
            if type(code) is not int:
                raise ValueError()
            if code in ERROR_STATUSES:
                headers = {'Retry-After': '2'} if code in {429, 503} else None
                return handler.reply(code, {'error': 'simulated_status_failure'}, headers)
            if code != 200:
                raise ValueError()
            payload = entry.get('body')
            if not valid_payload(reference, payload):
                raise ValueError()
            return handler.reply(200, payload)
        except (OSError, ValueError, UnicodeError, TypeError):
            # Missing/corrupt fixture data must never become COMPLETED evidence.
            return handler.reply(500, {'error': 'invalid_status_fixture'})


def valid_payload(reference, payload):
    if not isinstance(payload, dict):
        return False
    required = REQUIRED_STRINGS | REQUIRED_BOOLEANS
    if not required <= payload.keys() or not payload.keys() <= required | OPTIONAL_STRINGS:
        return False
    if payload['reference'] != reference:
        return False
    if any(not isinstance(payload[key], str) or not payload[key].strip() for key in REQUIRED_STRINGS):
        return False
    if any(type(payload[key]) is not bool for key in REQUIRED_BOOLEANS):
        return False
    if any(payload[key] is not None and not isinstance(payload[key], str)
           for key in OPTIONAL_STRINGS & payload.keys()):
        return False
    try:
        stamp = datetime.fromisoformat(payload['updated_at'].replace('Z', '+00:00'))
        return stamp.tzinfo is not None
    except ValueError:
        return False
