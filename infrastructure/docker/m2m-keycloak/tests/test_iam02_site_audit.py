import argparse
import json
from pathlib import Path, PurePosixPath
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import keycloak_site_audit as audit


class SiteAuditTests(unittest.TestCase):
    def model(self):
        return {'name':'sixpay','services':{'keycloak':{'image':audit.EXPECTED['image'],'command':['start'],
            'environment':{'KC_DB':'postgres','KC_DB_URL':'jdbc:postgresql://pg-sixpay-sandbox.laregionalesa.lan:5432/sixpay_keycloakdb?sslmode=verify-full&sslrootcert=/opt/keycloak/conf/pg-ca.pem',
            'KC_DB_USERNAME':'keycloak_app','KC_DB_PASSWORD':'SECRET-NOT-FOR-OUTPUT','KC_BOOTSTRAP_ADMIN_PASSWORD':'SECOND-SECRET',
            'KC_HOSTNAME':audit.EXPECTED['hostname'],'KC_HOSTNAME_ADMIN':audit.EXPECTED['hostname']+':9444',
            'KC_HTTP_ENABLED':'false','KC_HOSTNAME_STRICT':'true','KC_PROXY_HEADERS':'xforwarded',
            'KC_PROXY_TRUSTED_ADDRESSES':'192.168.0.1/32'},
            'ports':[{'host_ip':'127.0.0.1','target':8443,'published':'8643','protocol':'tcp'}],
            'networks':{'access':{}},'volumes':[{'type':'bind','source':'/opt/sixpay/secrets/keycloak/key.pem',
                'target':'/opt/keycloak/conf/key.pem','read_only':True}]}},
            'networks':{'access':{'name':'sixpay_access','external':True}}}

    def test_model_redacts_secrets_and_preserves_topology(self):
        report=audit.model_summary(self.model())
        result=json.dumps(report)
        self.assertNotIn('SECRET-NOT-FOR-OUTPUT',result)
        self.assertNotIn('SECOND-SECRET',result)
        self.assertEqual(report['project'],'sixpay')
        self.assertEqual(report['networks'][0]['name'],'sixpay_access')
        self.assertTrue(all(audit.check_target(report).values()))

    def test_jdbc_userinfo_and_password_never_printed(self):
        db=audit.jdbc({'KC_DB_URL':'jdbc:postgresql://user:SECRET@pg.example:5432/db?password=TOKEN&sslmode=verify-full'})
        self.assertTrue(db['url_credentials_or_unrecognized_options'])
        self.assertNotIn('SECRET',json.dumps(db))
        self.assertNotIn('TOKEN',json.dumps(db))

    def test_components_supported(self):
        db=audit.jdbc({'KC_DB_URL_HOST':'pg.example','KC_DB_URL_PORT':'5432','KC_DB_URL_DATABASE':'iamdb',
                       'KC_DB_URL_PROPERTIES':'?sslmode=verify-full&sslrootcert=/opt/keycloak/pg-ca.pem'})
        self.assertEqual(db['mode'],'components')
        self.assertEqual(db['sslmode'],'verify-full')
        self.assertEqual(db['database'],'iamdb')

    def test_unexpected_uri_never_echoed(self):
        self.assertIsNone(audit.origin('https://user:SECRET@host.test'))
        self.assertIsNone(audit.origin('https://host.test/?token=SECRET'))
        self.assertTrue(audit.jdbc({'KC_DB_URL':'invalid-SECRET'})['url_credentials_or_unrecognized_options'])

    def test_wildcard_port_blocked(self):
        model=self.model();model['services']['keycloak']['ports'][0]['host_ip']='0.0.0.0'
        self.assertFalse(audit.model_summary(model)['loopback_https_only'])

    def test_extra_port_blocked(self):
        model=self.model();model['services']['keycloak']['ports'].append({'host_ip':'127.0.0.1','target':9000,'published':9000})
        self.assertFalse(audit.model_summary(model)['loopback_https_only'])

    def test_runtime_redacts_environment_and_reports_bootstrap(self):
        raw={'Id':'a'*64,'Config':{'Env':['KC_DB_PASSWORD=SECRET','KC_BOOTSTRAP_ADMIN_PASSWORD=SECRET2'],
            'Labels':{'com.docker.compose.project':'sixpay','com.docker.compose.project.config_files':'/opt/sixpay/compose/compose-keycloak.yml'}},
            'State':{'Status':'running'},'HostConfig':{'PortBindings':{'8443/tcp':[{'HostIp':'127.0.0.1','HostPort':'8643'}]}}}
        r=audit.runtime_summary(raw,PurePosixPath('/opt/sixpay/compose/compose-keycloak.yml'),'sixpay')
        self.assertTrue(r['compose_file_matches'])
        self.assertTrue(r['iam']['bootstrap_password_set'])
        self.assertNotIn('SECRET',json.dumps(r))
        self.assertTrue(r['loopback_https_only'])

    def test_direct_alias_bypass_detected(self):
        model=self.model();model['services']['keycloak']['networks']['access']['aliases']=['iam-sandbox.laregionalebank.com']
        self.assertFalse(audit.check_target(audit.model_summary(model))['canonical_alias_absent'])

    def test_dry_run_never_docker(self):
        with tempfile.TemporaryDirectory() as d:
            f=Path(d)/'compose.yml';f.touch()
            args=argparse.Namespace(compose_file=str(f),env_file=None,context='default',project=None,dry_run=True)
            with patch.object(audit,'docker') as cmd:
                rc,result=audit.collect(args)
                self.assertEqual(rc,0);self.assertEqual(result['status'],'PLAN_ONLY')
                cmd.assert_not_called()

    def test_remote_context_blocked(self):
        with tempfile.TemporaryDirectory() as d:
            f=Path(d)/'compose.yml';f.touch()
            args=argparse.Namespace(compose_file=str(f),env_file=None,context='default',project=None,dry_run=False)
            with patch.object(audit.sys,'platform','linux'),patch.object(audit,'docker',return_value='{"Host":"tcp://remote:2375"}') as cmd:
                with self.assertRaises(audit.Blocked): audit.collect(args)
                self.assertEqual(cmd.call_count,1)

    def test_collect_without_container(self):
        with tempfile.TemporaryDirectory() as d:
            f=Path(d)/'compose.yml';f.touch()
            args=argparse.Namespace(compose_file=str(f),env_file=None,context='default',project=None,dry_run=False)
            output=['{"Host":"unix:///var/run/docker.sock"}',json.dumps(self.model()),'',
                    '{"Name":"sixpay_access","Driver":"bridge","IPAM":{"Config":[{"Subnet":"10.0.0.0/24"}]},"Containers":{}}']
            with patch.object(audit.sys,'platform','linux'),patch.object(audit,'docker',side_effect=output) as cmd:
                rc,result=audit.collect(args)
                self.assertEqual(rc,0)
                self.assertEqual(result['identity_status'],'NO_MATCHING_CONTAINER')
                self.assertEqual(result['admission'],'NOT_GRANTED')
                self.assertEqual(cmd.call_count,4)

    def test_no_sql_mutation(self):
        sql=(Path(__file__).resolve().parents[1]/'scripts'/'audit_native_keycloak.sql').read_text()
        self.assertIn('BEGIN READ ONLY;',sql)
        self.assertIn('ROLLBACK;',sql)
        self.assertNotRegex(sql.upper(),r'\b(INSERT INTO|DELETE FROM|UPDATE\s+PUBLIC|DROP TABLE|ALTER ROLE|CREATE DATABASE)\b')


if __name__=='__main__':
    unittest.main()
