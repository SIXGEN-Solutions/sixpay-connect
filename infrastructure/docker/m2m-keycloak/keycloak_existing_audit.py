"""Read-only assessment of an independently prepared Compose deployment; no adoption."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from urllib.parse import urlsplit

import keycloak_ops as ops
import keycloak_lifecycle as life
import keycloak_installation as ind


def assess(cfg, native, model, project):
    services = model.get('services', {})
    kc = services.get('keycloak', {})
    env = kc.get('environment', {})
    ports = kc.get('ports', [])
    results = {
        'Compose project': model.get('name') == project,
        'Dedicated CLI project': project == cfg['compose_project'],
        'Keycloak image': kc.get('image') == ops.keycloak_image(cfg),
        'Production start': kc.get('command') == ['start'],
        'Loopback HTTPS only': len(ports) == 1 and ports[0].get('host_ip') == '127.0.0.1'
            and str(ports[0].get('target')) == '8443'
            and str(ports[0].get('published')) == str(urlsplit(cfg['direct_origin']).port),
        'IAM SQL database and role': env.get('KC_DB_URL_DATABASE') == ops.database(cfg)
            and env.get('KC_DB_USERNAME') == ops.db_user(cfg),
        'Canonical issuer': env.get('KC_HOSTNAME') == cfg['issuer_origin'],
        'HTTPS only': env.get('KC_HTTP_ENABLED') == 'false',
        'Native SQL endpoint and TLS': False,
        'Dedicated native egress and IAM networks': False,
        'PostgreSQL probe image': services.get('postgres-ready', {}).get('image') == ops.pg_image(cfg),
        'Private proxy policy': False,
    }
    try:
        ind.native_env(native, env)
        results['Native SQL endpoint and TLS'] = (ind.extra_hosts_match(kc.get('extra_hosts'), native)
            and ind.ca_mount(kc.get('volumes', []), ind.PG_CA, native))
    except (ops.Blocked, KeyError, TypeError, ValueError):
        pass
    try:
        life.remote_proxy_guard(cfg, env)
        results['Private proxy policy'] = True
    except (ops.Blocked, KeyError, TypeError, ValueError):
        pass
    networks = model.get('networks', {})
    results['Dedicated native egress and IAM networks'] = all(
        networks.get(name, {}).get('external') is True and
        networks[name].get('name') == project + suffix
        for name, suffix in (('shared-postgres', '-pg-net'), ('private-iam', '-iam-net')))
    return results


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--environment', choices=('staging', 'production'), required=True)
    p.add_argument('--config', required=True)
    p.add_argument('--native-db-config', required=True)
    p.add_argument('--compose-file', required=True)
    p.add_argument('--env-file', required=True)
    p.add_argument('--existing-project', required=True)
    p.add_argument('--dry-run', action='store_true')
    a = p.parse_args(argv)
    try:
        cfg = ops.load_config(a.config, a.environment)
        life.guard(cfg)
        ops.require(ops.native_profile(cfg), 'Explicit native profile required')
        native = ind.load_native(a.native_db_config)
        compose = ops.external_file(a.compose_file)
        env = ops.external_file(a.env_file)
        ops.require(re.fullmatch(r'[a-z0-9][a-z0-9_-]{0,79}', a.existing_project), 'Exact existing project required')
        if a.dry_run:
            print('PLAN_ONLY: external Compose and inputs validated; no Docker or network request')
            return 0
        ops.require_host_platform(cfg)
        st = env.stat()
        ops.require(st.st_uid == os.geteuid() and st.st_mode & 0o077 == 0, 'Protected operator-owned dotenv required')
        ops.docker_context_guard(cfg)
        result = subprocess.run(['docker', '--context', cfg['docker_context'], 'compose', '-p', a.existing_project,
                                 '--env-file', str(env), '-f', str(compose), 'config', '--format', 'json'],
                                cwd=compose.parent, env=life.command_env(), capture_output=True, timeout=30)
        ops.require(result.returncode == 0 and len(result.stdout) <= 200000, 'Existing Compose model unavailable')
        outcomes = assess(cfg, native, json.loads(result.stdout), a.existing_project)
        for label, passed in outcomes.items():
            print(('PASS: ' if passed else 'GAP: ') + label)
        print('AUDIT_ONLY: no runtime, database, IAM or filesystem mutations; no adoption authorization')
        print('NOT_RUN: live TLS, SQL, IAM inventory and runtime identity')
        return 0 if all(outcomes.values()) else 3
    except (Exception, KeyboardInterrupt):
        print('BLOCKED: existing Compose audit could not complete', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
