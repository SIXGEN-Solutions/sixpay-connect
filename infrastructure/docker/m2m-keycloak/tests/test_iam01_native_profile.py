import argparse
import json
from pathlib import Path
import socket
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import iam_target as target
import keycloak_ops as ops
import keycloak_installation as ind
import keycloak_lifecycle as life
import keycloak_recovery as recovery
import keycloak_existing_audit as audit


class NativeProfileTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.ca = self.root / 'ca.pem'
        self.ca.touch()
        self.cfg = dict(environment='staging', compose_project='sixpay-keycloak-staging',
                        docker_context='default', direct_origin='https://iam.example.invalid:8643',
                        issuer_origin='https://iam.example.invalid', ca_file=str(self.ca),
                        allowed_addresses=['192.168.0.78'], approval_ref='CHG-TEST', native_profile={
                            'keycloak_image': 'quay.io/keycloak/keycloak:26.8.2-3', 'postgres_major':16,
                            'database':'sixpay_keycloakdb', 'username':'keycloak_app', 'direct_loopback':True})
        self.addCleanup(setattr, target, '_active', target._active)

    def test_explicit_profile_load_is_offline(self):
        f = self.root / 'ops.json'; f.write_text(json.dumps(self.cfg))
        with patch.object(ops.ssl, 'create_default_context'), patch.object(target.socket, 'getaddrinfo') as dns:
            cfg = ops.load_config(str(f), 'staging', self.root / 'repo')
            life.guard(cfg)
            self.assertEqual(ops.pg_image(cfg), 'postgres:16')
            self.assertEqual(ops.database(cfg), 'sixpay_keycloakdb')
            self.assertEqual(ops.db_user(cfg), 'keycloak_app')
            dns.assert_not_called()

    def test_legacy_defaults_unchanged(self):
        self.assertEqual(ops.keycloak_image({}), ops.IMAGE)
        self.assertEqual(ops.database({}), 'keycloakdb')
        self.assertEqual(ops.pg_image({}), 'postgres:15')
        self.assertFalse(ops.direct_loopback({}))

    def test_dedicated_native_only(self):
        with self.assertRaises(ops.Blocked): ops.require_native_strategy(self.cfg, None)
        ops.require_native_strategy(self.cfg, {'host':'pg.example.invalid'})

    def test_bad_profile_rejected(self):
        for change in ({'postgres_major':17}, {'database':'sixpaydb'}, {'username':'postgres'},
                       {'database': "a' OR true"}, {'keycloak_image':'latest'}, {'direct_loopback':'true'}):
            with self.subTest(change=change), self.assertRaises(ops.Blocked):
                ops.validate_native_profile({**self.cfg, 'native_profile':{**self.cfg['native_profile'], **change}})
        with self.assertRaises(ops.Blocked): ops.validate_native_profile({**self.cfg,'environment':'local'})

    def test_same_name_pins_only_direct_tcp(self):
        args = argparse.Namespace(environment='staging', base_url=self.cfg['direct_origin'],
            issuer_origin=self.cfg['issuer_origin'], ca_file=str(self.ca), allowed_address=['192.168.0.78'],
            approval_ref='CHG-TEST', on_host_direct=True, direct_loopback=True,
            realm=ops.REALM, client_id=ind.CLIENT)
        answers = [(socket.AF_INET, socket.SOCK_STREAM, socket.IPPROTO_TCP, '', ('192.168.0.78',443))]
        with patch.object(target.socket,'getaddrinfo',return_value=answers) as dns:
            target.configure(args,'verify',verifier=True)
            self.assertEqual(target._active.resolve()[0][-1],('127.0.0.1',8643))
            dns.assert_called_once()
            self.assertEqual(target._active.base, self.cfg['direct_origin'])
        with patch.object(target.socket,'getaddrinfo',return_value=answers):
            target.configure(args,'verify',verifier=True)
            with patch.object(target.socket,'socket') as sock:
                target._active.connect(('iam.example.invalid',8643))
                sock.return_value.connect.assert_called_once_with(('127.0.0.1',8643))
                with self.assertRaises(target.Blocked): target._active.connect(('iam.example.invalid',443))

    def test_canonical_dns_still_required(self):
        with patch.object(target.socket,'getaddrinfo',return_value=[(socket.AF_INET,socket.SOCK_STREAM,
                    socket.IPPROTO_TCP,'',('8.8.8.8',443))]), self.assertRaises(ops.Blocked):
            ops.http_reader(self.cfg,self.cfg['direct_origin'])

    def test_same_name_requires_explicit_opt_in(self):
        with self.assertRaises(target.Blocked): target.distinct_on_host_origins(self.cfg['direct_origin'],self.cfg['issuer_origin'])
        with self.assertRaises(target.Blocked): target.distinct_on_host_origins('https://iam.example.invalid:443',self.cfg['issuer_origin'],direct_loopback=True)
        with self.assertRaises(target.Blocked): target.distinct_on_host_origins('https://else.example.invalid:8643',self.cfg['issuer_origin'],direct_loopback=True)

    def test_child_policy_propagated(self):
        self.assertIn('--direct-loopback', ind.target_cli_args(self.cfg))
        self.assertIn('--on-host-direct', ind.target_cli_args(self.cfg))

    def test_postgres_version_exact_major(self):
        with patch.object(ind,'read',return_value='160016'):
            self.assertEqual(recovery.pg_version(self.cfg,[]),160016)
        with patch.object(ind,'read',return_value='150019'), self.assertRaises(ops.Blocked):
            recovery.pg_version(self.cfg,[])

    def test_pg16_restore_evidence_mandatory(self):
        path=self.root/'backup.dump'; path.touch()
        with self.assertRaises(ops.Blocked): recovery.source_version(path,'a'*64,True,16)
        ev=path.with_suffix('.dump.evidence.json'); ev.write_text(json.dumps({'sha256':'a'*64,'postgres_version_num':160016})); ev.chmod(0o600)
        self.assertEqual(recovery.source_version(path,'a'*64,False,16),160016)
        with self.assertRaises(ops.Blocked): recovery.source_version(path,'a'*64,False,15)

    def test_runtime_identity_and_legacy_database_rejected(self):
        env={'KC_DB':'postgres','KC_HTTP_ENABLED':'false','KC_HOSTNAME_STRICT':'true',
             'KC_HOSTNAME':self.cfg['issuer_origin'],'KC_DB_URL_DATABASE':'sixpay_keycloakdb',
             'KC_DB_USERNAME':'keycloak_app','KC_DB_SCHEMA':'public',
             'KC_DB_URL_HOST':self.cfg['compose_project']+'-postgres','KC_DB_URL_PORT':'5432',
             'KC_HOSTNAME_ADMIN':self.cfg['issuer_origin']+':9444','KC_PROXY_HEADERS':'xforwarded',
             'KC_PROXY_TRUSTED_ADDRESSES':'192.168.0.1/32'}
        life.runtime_guard(self.cfg, env, native=True)
        with self.assertRaises(ops.Blocked): life.runtime_guard(self.cfg, env, native=False)
        with self.assertRaises(ops.Blocked): life.runtime_guard(self.cfg, {**env,'KC_DB_URL_DATABASE':'keycloakdb'}, native=True)

    def test_overlay_keeps_database_names_out_of_sql_interpolation(self):
        path=Path(ops.ROOT)/'docker-compose.native-profile.yml'
        text=path.read_text()
        self.assertIn('SELECT current_database(), current_user',text)
        self.assertIn('"$$PGDATABASE|$$PGUSER"',text)
        self.assertNotIn("current_database() = '${",text)
        self.assertIn('KEYCLOAK_PG_CLIENT_IMAGE:?',text)

    def test_external_compose_never_adopts_shared_network(self):
        cfg=self.cfg; model={'name':'sixpay','services':{'keycloak':{'image':ops.keycloak_image(cfg),
            'environment':{},'networks':{'sixpay_access':{}}}},'networks':{'sixpay_access':{'external':True,'name':'sixpay_access'}}}
        result=audit.assess(cfg,{},model,'sixpay')
        self.assertFalse(result['Dedicated CLI project'])
        self.assertFalse(result['Dedicated native egress and IAM networks'])
        self.assertTrue(result['Keycloak image'])


if __name__ == '__main__': unittest.main()
