"""Controlled post-retirement qualification; never replay initialization."""
import argparse
import getpass
import hmac
import json
import re
import sys

import keycloak_ops as ops
import keycloak_lifecycle as life
import keycloak_installation as ind


def expected_inventory(path):
    path = ops.external_file(path)
    ops.require(path.stat().st_size <= 65536, 'Identity evidence too large')
    with path.open(encoding='utf-8-sig') as stream:
        data = json.load(stream, object_pairs_hook=ops.unique_object)
    keys = {'master', 'human', 'realm', 'client', 'service'} | ind.SCOPES
    ops.require(isinstance(data, dict) and set(data) == keys and
                all(ind.uuid(v) for v in data.values()) and
                len(set(data.values())) == len(data), 'Exact independently recorded IAM UUID inventory required')
    return data


def check_runtime(cfg, args, native, model):
    ind.storage_guard(cfg, args, native, args.container_id)
    ops.check(life.target(cfg, args.container_id, native=native) == ('running', 'healthy'),
              'Healthy final runtime required')
    ind.match_runtime(cfg, args.container_id, model, False)


def qualify(cfg, args, env, directory, native, expected):
    ops.require(sys.stdin.isatty(), 'Interactive terminal required')
    initial_hash = ind.fingerprint(env)
    compose, model = life.prepare(cfg, env, native)
    ops.require(all(model['services']['keycloak']['environment'].get(k) is None for k in ind.BOOTSTRAP),
                'Bootstrap-free final Compose model required')
    check_runtime(cfg, args, native, model)
    ind.readiness(cfg, compose, native)
    if cfg.get("environment", "local") == "local":
        ops.verify_docker(cfg)
    else:
        ops.verify_docker(cfg, args.container_id)
    ops.verify_http(cfg)
    # Independently recorded permanent admin, realm, client, service account and scope IDs.
    password = getpass.getpass('Permanent IAM administrator password (current state): ')
    try:
        first, digest = ind.inventory(cfg, args, password, retired=True)
        ops.check(first == expected, 'Current IAM inventory differs from independently recorded UUIDs')
        # The existing integrated verifier performs no administrative mutations.
        ind.child(cfg, 'bootstrap_iam.py', ind.iam_args(cfg, args) +
                  ['--realm-id', expected['realm'], '--verify'])
        second, digest_after = ind.inventory(cfg, args, password, retired=True)
        ops.check(second == expected and hmac.compare_digest(digest, digest_after),
                  'IAM identity or credential changed within qualification window')
    finally:
        password = None
    ops.require(ind.fingerprint(env) == initial_hash, 'Final dotenv changed during qualification')
    _, final_model = life.prepare(cfg, env, native)
    ops.require(final_model == model, 'Final Compose model changed during qualification')
    check_runtime(cfg, args, native, model)
    print('PASS: post-retirement IAM UUIDs, permanent access, policy and current credential stability')
    print('NOT_RUN: historical pre-retirement technical secret continuity (previous in-memory digest unavailable)')
    if directory is not None:
        ind.backup(cfg, compose, directory, 'post-initialization')
    print('QUALIFIED_CURRENT_STATE: no IAM writes or Keycloak recreation')
    print('NOT_RUN: restore, partner runtime proof, encrypted offsite copy and production admission')
    return 0


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--environment', choices=ops.ENVIRONMENTS, required=True)
    p.add_argument('--config', required=True)
    p.add_argument('--container-id', required=True)
    db = p.add_mutually_exclusive_group(required=True)
    db.add_argument('--postgres-container-id')
    db.add_argument('--native-db-config')
    p.add_argument('--env-file', required=True)
    p.add_argument('--expected-ids', required=True, help='External nonsecret JSON with exact recorded IAM UUIDs')
    p.add_argument('--bootstrap-user', required=True)
    p.add_argument('--backup-dir', help='Optional protected external backup directory')
    p.add_argument('--confirm', help='Exact project and attestation of exclusive operator window')
    p.add_argument('--dry-run', action='store_true')
    p.add_argument('--dry-run-confirmed', action='store_true', help='Attest prior reviewed dry-run for non-LOCAL finalization')
    args = p.parse_args(argv)
    try:
        cfg = ops.load_config(args.config, args.environment)
        life.guard(cfg)
        ops.validate_review(cfg, args)
        ops.require(ind.full_id(args.container_id) and
                    (args.native_db_config or ind.full_id(args.postgres_container_id)),
                    'Exact full container IDs required')
        ops.require(re.fullmatch(r'[a-zA-Z0-9_.-]{1,80}', args.bootstrap_user) and
                    args.bootstrap_user not in (ind.PERMANENT, ind.CLIENT), 'Exact previous bootstrap username required')
        expected = expected_inventory(args.expected_ids)
        args.master_id = expected['master']
        env = ops.external_file(args.env_file)
        native = ind.load_native(args.native_db_config) if args.native_db_config else None
        ops.require_native_strategy(cfg, native)
        directory = ind.protected_dir(args.backup_dir) if args.backup_dir else None
        if args.dry_run:
            print('PLAN_ONLY: offline finalization inputs validated; no Docker, network or writes')
            return 0
        ops.confirm_operation(cfg, args)
        return qualify(cfg, args, env, directory, native, expected)
    except ops.Failed as exc:
        print('FAILED: ' + str(exc), file=sys.stderr)
        return 3
    except ops.Blocked as exc:
        print('BLOCKED: ' + str(exc), file=sys.stderr)
        return 2
    except (Exception, KeyboardInterrupt):
        print('BLOCKED: finalization verification or archive incomplete; inspect before retry', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
