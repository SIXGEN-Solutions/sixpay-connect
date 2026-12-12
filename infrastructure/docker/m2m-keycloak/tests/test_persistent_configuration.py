"""Static checks only. Runtime Compose rendering and LIVE proof are separate."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]


class PersistentConfigurationTest(unittest.TestCase):
    def load(self, name):
        return (ROOT / name).read_text(encoding='utf-8')

    def test_common_image_and_private_readiness(self):
        text = self.load('docker-compose.common.yml')
        self.assertIn('quay.io/keycloak/keycloak:26.8.1', text)
        self.assertIn('KC_HEALTH_ENABLED:', text)
        self.assertIn('/health/ready', text)
        self.assertNotIn('ports:', text)
        self.assertNotIn('start-dev', text)
        self.assertNotIn('import-realm', text)

    def test_h2_is_persistent(self):
        text = self.load('docker-compose.h2.yml')
        self.assertIn('KC_DB: dev-file', text)
        self.assertIn('keycloak-h2-data:/opt/keycloak/data', text)
        self.assertNotIn('external: true', text)

    def test_pg_is_shared_and_guarded(self):
        text = self.load('docker-compose.postgres.yml')
        for expected in ('KC_DB: postgres', 'KC_DB_SCHEMA: public',
                         'KC_DB_URL_DATABASE: keycloakdb',
                         'KC_DB_USERNAME: keycloak_user', 'external: true',
                         'service_completed_successfully', 'psql -X -w',
                         'postgres:15', 'PGDATABASE: keycloakdb'):
            self.assertIn(expected, text)
        self.assertNotIn('ports:', text)
        self.assertNotIn('POSTGRES_PASSWORD:', text)
        self.assertNotIn('sixpaydb', text)

    def test_local_fixture_not_production(self):
        local = self.load('docker-compose.local.yml')
        prod = self.load('docker-compose.production.yml')
        self.assertIn('start-dev', local)
        self.assertIn('--import-realm', local)
        self.assertIn('./realm:/opt/keycloak/data/import:ro', local)
        self.assertIn('127.0.0.1:', local)
        self.assertIn('command: ["start"]', prod)
        self.assertIn('KC_DB: postgres', prod)
        self.assertIn("KC_HTTP_ENABLED: 'false'", prod)
        self.assertIn('KC_HTTPS_CERTIFICATE_KEY_FILE:', prod)
        self.assertIn('create_host_path: false', prod)
        self.assertIn('127.0.0.1:', prod)
        for forbidden in ('start-dev', '--import-realm', 'SIXPAY_M2M_TEST_CLIENT_SECRET',
                          'dev-file', ':8080', ':9000', 'vault'):
            self.assertNotIn(forbidden, prod)

    def test_bootstrap_credentials_optional_after_initialization(self):
        for overlay in ('docker-compose.local.yml', 'docker-compose.production.yml'):
            text = self.load(overlay)
            for name in ('KC_BOOTSTRAP_ADMIN_USERNAME', 'KC_BOOTSTRAP_ADMIN_PASSWORD'):
                lines = [line.strip() for line in text.splitlines()
                         if line.strip().startswith(name + ':')]
                self.assertEqual(lines, [name + ': ${' + name + ':-}'], overlay)
        local = self.load('docker-compose.local.yml')
        self.assertIn('${SIXPAY_M2M_TEST_CLIENT_SECRET:?', local)

    def test_example_secrets_are_empty(self):
        for mode in ('h2', 'postgres', 'production'):
            text = self.load(f'config/{mode}/.env.example')
            for line in text.splitlines():
                if '=' in line and not line.startswith('#'):
                    name, value = line.split('=', 1)
                    if name.endswith(('PASSWORD', 'SECRET')):
                        self.assertEqual(value, '', name)

    def test_db_script_non_destructive(self):
        text = self.load('scripts/prepare-keycloak-db.sql')
        self.assertIn('CREATE DATABASE keycloakdb OWNER keycloak_user', text)
        self.assertIn('NOSUPERUSER NOCREATEDB NOCREATEROLE', text)
        self.assertIn('\\if :new_db', text)
        self.assertNotIn('DROP ', text.upper())
        self.assertNotIn('sixpaydb', text)
        self.assertNotIn('ALTER ROLE', text.upper())
        self.assertNotIn('TRUNCATE ', text.upper())


if __name__ == '__main__':
    unittest.main()
