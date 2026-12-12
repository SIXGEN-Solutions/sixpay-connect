"""Offline safety checks; run with unittest discovery."""
import importlib.util
from pathlib import Path
import unittest
from unittest.mock import Mock, patch

spec = importlib.util.spec_from_file_location('kci03', Path(__file__).resolve().parents[1]/'scripts'/'bootstrap_keycloak.py')
k = importlib.util.module_from_spec(spec)
spec.loader.exec_module(k)

class BootstrapSafetyTests(unittest.TestCase):
    def test_origin_rejects_remote_and_ambiguous(self):
        for url in ('https://example.com:8543','http://localhost:8181/path','http://user@localhost:8181','http://localhost','http://localhost:8181?x=1'):
            with self.subTest(url=url), self.assertRaises(k.Blocked):
                k.origin(url)
    def test_loopback(self):
        self.assertEqual(k.origin('https://localhost:8543/'),'https://localhost:8543')
    def test_readonly_blocks_mutations_before_network(self):
        api=k.API('http://localhost:8181',readonly=True)
        for method in ('POST','PUT','DELETE'):
            with self.assertRaises(k.Blocked):
                api.call('/admin/realms/master/users',method,{})
    def test_exact_ambiguous(self):
        api=Mock()
        api.get.return_value=[{'id':'1','username':'admin'},{'id':'2','username':'admin'}]
        with self.assertRaises(k.Blocked):
            k.exact(api,'/admin/realms/master/users','username','admin')
    def test_exact_wrong_identity(self):
        api=Mock()
        api.get.return_value=[{'id':'1','username':'other'}]
        with self.assertRaises(k.Blocked):
            k.exact(api,'/admin/realms/master/users','username','admin')
    def test_temporary_marker(self):
        self.assertTrue(k.temporary({'attributes':{'is_temporary_admin':['true']}}))
        self.assertFalse(k.temporary({'attributes':{'is_temporary_admin':['false']}}))
        self.assertFalse(k.temporary({}))
    def test_human_missing_admin_role(self):
        api=Mock()
        api.get.side_effect=[{'id':'1','enabled':True},[]]
        with self.assertRaises(k.Blocked):
            k.verify_human(api,{'id':'1'})
    def test_human_temporary_rejected(self):
        api=Mock()
        api.get.return_value={'id':'1','enabled':True,'attributes':{'is_temporary_admin':['true']}}
        with self.assertRaises(k.Blocked):
            k.verify_human(api,{'id':'1'})

    def test_refresh_after_profile_before_create(self):
        api=Mock()
        args=Mock(apply=True, verify=False, iam_user='permanent', operator='admin')
        events=[]
        api.login.side_effect=lambda *a: events.append('login')
        api.write.side_effect=lambda *a: events.append('write')
        api.get.return_value={'name':'admin','id':'role'}
        def prompt(*a):
            events.append('input')
            return 'name@example.invalid'
        with patch.object(k,'exact',side_effect=[None,None,{'id':'new'}]), patch('builtins.input',side_effect=prompt), patch.object(k,'verify_human'), patch.object(k,'API'):
            k.human(api,args,'new-password','old-password')
        self.assertEqual(events,['input','input','input','login','write','write'])

    def test_refresh_refuses_identity_created_during_input(self):
        api=Mock()
        args=Mock(apply=True, verify=False, iam_user='permanent', operator='admin')
        api.get.return_value={'name':'admin','id':'role'}
        with patch.object(k,'exact',side_effect=[None,{'id':'other'}]), patch('builtins.input',return_value='name@example.invalid'):
            with self.assertRaises(k.Blocked):
                k.human(api,args,'new-password','old-password')
        api.write.assert_not_called()

if __name__=='__main__': unittest.main()
