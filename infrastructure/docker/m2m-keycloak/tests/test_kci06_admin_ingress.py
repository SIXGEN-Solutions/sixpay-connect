"""Static guardrails for the KCI-06 administrative ingress candidate."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

class AdminIngressTest(unittest.TestCase):
    def test_admin_origin_is_required_only_in_overlay(self):
        overlay = (ROOT / 'config/kci06/docker-compose.kci06.yml').read_text(encoding='utf-8')
        base = (ROOT / 'docker-compose.production.yml').read_text(encoding='utf-8')
        self.assertIn('KC_HOSTNAME_ADMIN: ${KEYCLOAK_ADMIN_HTTPS_HOSTNAME:?', overlay)
        self.assertNotIn('KC_HOSTNAME_ADMIN:', base)
        self.assertIn('127.0.0.1:${KEYCLOAK_HTTPS_PORT:-8543}:8443', base)

    def test_public_and_private_routes(self):
        config = (ROOT / 'config/kci06/Caddyfile.kci06.example').read_text(encoding='utf-8')
        public, private = config.split('{$SIXPAY_IAM_ADMIN_ORIGIN} {', 1)
        public = public.split('\niam-sandbox.laregionalebank.com {', 1)[1]
        self.assertIn('remote_ip {$SIXPAY_IAM_ADMIN_ALLOWED_CIDRS}', public)
        self.assertIn('path /realms/master /realms/master/* /resources /resources/*', public)
        self.assertIn('handle @private_admin_frontend', public)
        self.assertNotIn('/admin/*', public)
        self.assertIn('handle @oidc_read', public)
        self.assertIn('handle @oidc_token', public)
        self.assertIn('bind {$SIXPAY_IAM_ADMIN_BIND}', private)
        self.assertIn('respond @outside_admin "Forbidden" 403', private)
        self.assertLess(private.index('respond @outside_admin'), private.index('handle @admin_paths'))
        self.assertIn('path /admin /admin/* /resources /resources/* /realms/master /realms/master/*', private)
        self.assertIn('respond "Forbidden" 403', private)
        self.assertNotIn('tls_insecure_skip_verify', config)
        self.assertIn('tls_trust_pool file /etc/caddy/certs/iam-upstream-ca.pem', config)

if __name__ == '__main__':
    unittest.main()
