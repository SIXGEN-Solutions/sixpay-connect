"""Regression tests for Docker unset markers and post-retirement verification."""
import argparse
import json
from contextlib import ExitStack
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import keycloak_ops as ops
import keycloak_lifecycle as life
import keycloak_installation as ind
import keycloak_finalize as final


class RuntimeEnvTests(unittest.TestCase):
    def test_absent_markers_and_empty_values(self):
        self.assertEqual(life.parse_runtime_env(['KC_DB=postgres', *ind.BOOTSTRAP,
                                                'EMPTY=', 'VALUE=a=b']),
                         {'KC_DB': 'postgres', 'EMPTY': '', 'VALUE': 'a=b'})

    def test_duplicates_including_unset_marker(self):
        for values in (['X=1', 'X=2'], ['X', 'X'], ['X', 'X='], ['X=1', 'X']):
            with self.subTest(values=values), self.assertRaises(ops.Blocked):
                life.parse_runtime_env(values)

    def test_malformed_shape(self):
        for value in (None, {}, 'X', [None], [''], ['=bad'], ['A\x00=bad']):
            with self.subTest(value=value), self.assertRaises(ops.Blocked):
                life.parse_runtime_env(value)

    def test_match_runtime_unset_bootstrap(self):
        model = {'services': {'keycloak': {'environment': {
            'KC_DB': 'postgres', **dict.fromkeys(ind.BOOTSTRAP)}, 'volumes': []}}}
        for items in (['KC_DB=postgres'], ['KC_DB=postgres', *ind.BOOTSTRAP]):
            with patch.object(ops, 'docker', side_effect=[json.dumps(items), '[]', 'sha256:test', 'sha256:test']):
                self.assertEqual(ind.match_runtime({}, 'id', model, False), {'KC_DB': 'postgres'})

    def test_match_runtime_rejects_actual_bootstrap_values(self):
        model = {'services': {'keycloak': {'environment': dict.fromkeys(ind.BOOTSTRAP), 'volumes': []}}}
        for key in ind.BOOTSTRAP:
            for value in ('', 'test-only'):
                with patch.object(ops, 'docker', return_value=json.dumps([key + '=' + value])), self.assertRaises(ops.Blocked):
                    ind.match_runtime({}, 'id', model, False)

    def test_unset_required_variable_rejected(self):
        model = {'services': {'keycloak': {'environment': {'KC_DB': 'postgres'}, 'volumes': []}}}
        with patch.object(ops, 'docker', return_value='["KC_DB"]'), self.assertRaises(ops.Blocked):
            ind.match_runtime({}, 'id', model, False)


class FinalQualificationTests(unittest.TestCase):
    def setUp(self):
        self.stack = ExitStack()
        self.addCleanup(self.stack.close)
        def mock(module, name, **kw):
            return self.stack.enter_context(patch.object(module, name, **kw))
        self.expected = {'realm': 'recorded-realm'}
        self.args = argparse.Namespace(container_id='a'*64)
        self.cfg = {'compose_project': 'lab'}
        model = {'services': {'keycloak': {'environment': dict.fromkeys(ind.BOOTSTRAP)}}}
        mock(final.sys.stdin, 'isatty', return_value=True)
        mock(ind, 'fingerprint', return_value='unchanged')
        mock(life, 'prepare', return_value=(['compose'], model))
        mock(final, 'check_runtime')
        mock(ind, 'readiness')
        mock(ops, 'verify_docker')
        mock(ops, 'verify_http')
        mock(final.getpass, 'getpass', return_value='test-only')
        mock(ind, 'iam_args', return_value=[])
        self.inventory = mock(ind, 'inventory', return_value=(self.expected, b'fixture'))
        self.child = mock(ind, 'child')
        self.backup = mock(ind, 'backup')
        self.run = mock(life, 'run')

    def qualify(self):
        return final.qualify(self.cfg, self.args, Path('final.env'), Path('backup'), None, self.expected)

    def test_success_no_mutation(self):
        self.assertEqual(self.qualify(), 0)
        self.child.assert_called_once_with(self.cfg, 'bootstrap_iam.py',
                                           ['--realm-id', 'recorded-realm', '--verify'])
        self.backup.assert_called_once_with(self.cfg, ['compose'], Path('backup'), 'post-initialization')
        self.run.assert_not_called()

    def test_wrong_inventory_blocks_before_backup(self):
        self.inventory.return_value = ({'realm': 'wrong'}, b'fixture')
        with self.assertRaises(ops.Failed):
            self.qualify()
        self.child.assert_not_called()
        self.backup.assert_not_called()
        self.run.assert_not_called()

    def test_changed_secret_blocks_backup(self):
        self.inventory.side_effect = [(self.expected, b'first'), (self.expected, b'second')]
        with self.assertRaises(ops.Failed):
            self.qualify()
        self.backup.assert_not_called()


if __name__ == '__main__':
    unittest.main()
