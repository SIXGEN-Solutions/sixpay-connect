"""KCI-07 operational entry point. LOCAL verification and guarded lifecycle."""
import argparse
import ipaddress
import json
import os
from pathlib import Path
import re
import ssl
import subprocess
import sys
from urllib.error import HTTPError
from urllib.parse import urlsplit
from urllib.request import Request

ROOT = Path(__file__).resolve().parent
REPO = ROOT.parents[2]
IMAGE = 'quay.io/keycloak/keycloak:26.8.1'
REALM = 'sixpay-m2m'
OPERATIONS = ('install', 'initialize', 'start', 'verify', 'restart', 'stop',
              'backup', 'restore', 'upgrade', 'rollback', 'reset')
ENVIRONMENTS = ('local', 'staging', 'production')
FIELDS = {'environment', 'compose_project', 'docker_context', 'direct_origin',
          'issuer_origin', 'ca_file', 'allowed_addresses', 'approval_ref'}


class Blocked(Exception):
    """A safe, fixed diagnostic (never include input values)."""


class Failed(Exception):
    """A check demonstrated nonconformity."""


def require(condition, message):
    if not condition:
        raise Blocked(message)


def check(condition, message):
    if not condition:
        raise Failed(message)


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, 'Duplicate JSON key')
        result[key] = value
    return result


def external_file(value, repo=REPO):
    require(isinstance(value, str) and bool(value), 'External file path required')
    path = Path(value)
    require(path.is_absolute(), 'External path must be absolute')
    path = path.resolve(strict=True)
    require(path.is_file() and not path.is_relative_to(repo.resolve()),
            'File must exist outside repository')
    return path


def origin(value, explicit_port=False):
    require(isinstance(value, str) and value.startswith('https://') and
            not any(c.isspace() or ord(c) < 33 or ord(c) == 127 or c in '\\?#@' for c in value),
            'Canonical HTTPS origin required')
    try:
        parsed = urlsplit(value)
        host, port = parsed.hostname, parsed.port
    except ValueError:
        raise Blocked('Invalid HTTPS origin') from None
    require(host and not parsed.path and not parsed.query and not parsed.fragment and
            not parsed.username and not parsed.password and (port is None or port > 0) and
            (not explicit_port or port is not None), 'Invalid HTTPS origin or missing explicit port')
    try:
        address = ipaddress.ip_address(host)
        require('%' not in host and not getattr(address, 'ipv4_mapped', None), 'Invalid IP origin')
    except ValueError:
        require(len(host) <= 253 and all(re.fullmatch(r'[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?', x)
                                         for x in host.split('.')), 'Invalid DNS name')
    spelling = 'https://' + ('[' + host + ']' if ':' in host else host)
    spelling += ':' + str(port) if port is not None else ''
    require(value == spelling, 'Use canonical origin spelling')
    return value


def load_config(path, environment, repo=REPO):
    file = external_file(path, repo)
    require(file.stat().st_size <= 65536, 'Configuration too large')
    with file.open(encoding='utf-8-sig') as stream:
        cfg = json.load(stream, object_pairs_hook=unique_object)
    require(isinstance(cfg, dict) and set(cfg) == FIELDS, 'Invalid configuration fields')
    require(cfg['environment'] == environment, 'Environment mismatch')
    require(isinstance(cfg['compose_project'], str) and
            re.fullmatch(r'[a-z0-9][a-z0-9_-]{0,79}', cfg['compose_project']), 'Invalid Compose project')
    require(isinstance(cfg['docker_context'], str) and
            re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9_.-]{0,79}', cfg['docker_context']), 'Invalid Docker context')
    origin(cfg['direct_origin'], True)
    origin(cfg['issuer_origin'])
    require(cfg['direct_origin'] != cfg['issuer_origin'], 'Direct and issuer origins must be distinct')
    cfg['ca_file'] = str(external_file(cfg['ca_file'], repo))
    ssl.create_default_context(cafile=cfg['ca_file'])
    addresses = cfg['allowed_addresses']
    require(isinstance(addresses, list) and all(isinstance(x, str) for x in addresses), 'Invalid address list')
    if environment == 'local':
        require(not addresses and cfg['approval_ref'] is None, 'Remote approval fields forbidden in LOCAL')
    else:
        networks = tuple(ipaddress.ip_network(x) for x in ('10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16', 'fc00::/7'))
        require(addresses and isinstance(cfg['approval_ref'], str) and
                re.fullmatch(r'[A-Za-z0-9_.:/-]{1,120}', cfg['approval_ref']), 'Remote approval and exact addresses required')
        for value in addresses:
            addr = ipaddress.ip_address(value)
            require('%' not in value and not getattr(addr, 'ipv4_mapped', None) and
                    any(addr.version == n.version and addr in n for n in networks), 'Remote address must be private')
    return cfg


def docker(cfg, *args):
    # Explicit context; never honor ambient Docker endpoint/TLS overrides.
    env = {k: v for k, v in os.environ.items() if k.upper() not in
           {'DOCKER_HOST', 'DOCKER_CONTEXT', 'DOCKER_TLS', 'DOCKER_TLS_VERIFY', 'DOCKER_CERT_PATH', 'DOCKER_API_VERSION'}}
    result = subprocess.run(['docker', '--context', cfg['docker_context'], *args],
                            cwd=ROOT, env=env, shell=False, capture_output=True,
                            text=True, encoding='utf-8', errors='replace', timeout=20)
    require(result.returncode == 0, 'Docker read-only command failed')
    require(len(result.stdout) <= 200000, 'Docker response too large')
    return result.stdout.strip()


def verify_docker(cfg):
    endpoint = docker(cfg, 'context', 'inspect', cfg['docker_context'], '--format', '{{json .Endpoints.docker}}')
    host = json.loads(endpoint).get('Host')
    require(host in ('unix:///var/run/docker.sock', 'npipe:////./pipe/docker_engine',
                     'npipe:////./pipe/dockerDesktopLinuxEngine'), 'Docker context is not an approved local endpoint')
    ids = docker(cfg, 'ps', '-a', '--filter', 'label=com.docker.compose.project=' + cfg['compose_project'],
                 '--filter', 'label=com.docker.compose.service=keycloak', '--format', '{{.ID}}').splitlines()
    check(len(ids) == 1 and re.fullmatch(r'[a-f0-9]{12,64}', ids[0]), 'Expected exactly one Keycloak container')
    # Only selected fields; never inspect full container configuration or environment.
    fmt = '{{.State.Status}}\n{{.State.Health.Status}}\n{{.Config.Image}}\n{{json .NetworkSettings.Ports}}\n{{json .Config.Labels}}'
    values = docker(cfg, 'inspect', '--type', 'container', '--format', fmt, ids[0]).splitlines()
    require(len(values) == 5, 'Unexpected Docker inspection representation')
    state, health, image, ports_json, labels_json = values
    labels = json.loads(labels_json)
    check(labels.get('com.docker.compose.project') == cfg['compose_project'] and
          labels.get('com.docker.compose.service') == 'keycloak', 'Container identity mismatch')
    check(state == 'running' and health == 'healthy', 'Keycloak is not running and healthy')
    check(image == IMAGE, 'Keycloak image differs from qualified version')
    ports = json.loads(ports_json)
    expected_port = str(urlsplit(cfg['direct_origin']).port)
    bindings = ports.get('8443/tcp') or []
    check(bool(bindings) and all(b.get('HostIp') in ('127.0.0.1', '::1') and
                                 b.get('HostPort') == expected_port for b in bindings), 'Unexpected HTTPS port binding')
    check(not any(value for key, value in ports.items() if key != '8443/tcp'), 'Unexpected additional published port')
    print('PASS: Docker target, image, health and loopback-only port bindings')


def explicit_port(value):
    return value if urlsplit(value).port is not None else value + ':443'


def http_reader(cfg, value):
    # Reuse the existing approved target policy for DNS pinning, TLS, no proxy/redirect.
    import iam_target
    base = explicit_port(value)
    args = argparse.Namespace(environment='local', base_url=base, issuer_origin=cfg['issuer_origin'],
                              ca_file=cfg['ca_file'], allowed_address=[], approval_ref=None,
                              realm=REALM, client_id='sixpay-m2m-admin')
    iam_target.configure(args, 'verify', verifier=True)
    opener = iam_target.make_opener(base, cfg['ca_file'])

    def get(path):
        try:
            with opener.open(Request(base + path, headers={'Accept': 'application/json'}), timeout=10) as response:
                raw = response.read(1_000_001)
                require(len(raw) <= 1_000_000, 'HTTP response too large')
                return response.status, raw
        except HTTPError as exc:
            with exc:
                return exc.code, b''
    return get


def verify_oidc(cfg, get):
    realm = '/realms/' + REALM
    expected = cfg['issuer_origin'] + realm
    status, body = get(realm + '/.well-known/openid-configuration')
    check(status == 200, 'OIDC discovery unavailable')
    data = json.loads(body)
    check(data.get('issuer') == expected and
          data.get('jwks_uri') == expected + '/protocol/openid-connect/certs' and
          data.get('token_endpoint') == expected + '/protocol/openid-connect/token', 'OIDC canonical URL mismatch')
    status, body = get(realm + '/protocol/openid-connect/certs')
    check(status == 200, 'JWKS unavailable')
    keys = json.loads(body).get('keys')
    check(isinstance(keys, list), 'Invalid JWKS representation')
    signing_keys = {tuple(k[x] for x in ('kid', 'n', 'e')) for k in keys
                    if isinstance(k, dict) and k.get('kty') == 'RSA' and
                    k.get('alg') == 'RS256' and k.get('use') == 'sig' and
                    all(isinstance(k.get(x), str) and k[x] for x in ('kid', 'n', 'e'))}
    check(bool(signing_keys), 'No advertised RS256 signing key')
    return signing_keys


def verify_http(cfg):
    direct = http_reader(cfg, cfg['direct_origin'])
    direct_keys = verify_oidc(cfg, direct)
    print('PASS: Direct Keycloak HTTPS, discovery and JWKS')
    public = http_reader(cfg, cfg['issuer_origin'])
    check(verify_oidc(cfg, public) == direct_keys, 'Direct and canonical signing keys differ')
    for path in ('/admin/', '/admin/realms', '/health/ready', '/metrics'):
        status, _ = public(path)
        check(status == 403, 'Canonical ingress did not deny a protected path with HTTP 403')
    print('PASS: Canonical HTTPS, discovery, JWKS and protected path denial from current source')


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('operation', choices=OPERATIONS)
    parser.add_argument('--environment', choices=ENVIRONMENTS, required=True)
    parser.add_argument('--config', required=True, help='Absolute path to external nonsecret JSON')
    parser.add_argument('--dry-run', action='store_true', help='Offline configuration validation only')
    parser.add_argument('--env-file', help='External Compose dotenv for install preparation')
    parser.add_argument('--container-id', help='Full existing container ID for lifecycle')
    parser.add_argument('--postgres-container-id', help='Full dedicated LOCAL PostgreSQL container ID')
    parser.add_argument('--confirm', help='Explicit dedicated project confirmation')
    parser.add_argument('--deploy', action='store_true', help='Install a fresh Keycloak; default install only prepares')
    parser.add_argument('--native-db-config', help='External approved native PostgreSQL target JSON')
    parser.add_argument('--final-env-file', help='External bootstrap-free dotenv for initialize')
    parser.add_argument('--backup-dir', help='Existing restricted external directory for initialization backups')
    parser.add_argument('--master-id', help='Independently confirmed master UUID for initialize')
    parser.add_argument('--bootstrap-id', help='Independently confirmed temporary user UUID')
    parser.add_argument('--bootstrap-user', help='Exact temporary master administrator username')
    parser.add_argument(
        '--resume-permanent-admin-id',
        help='Explicit existing permanent administrator UUID for controlled initialization resume'
    )
    parser.add_argument('--archive', help='External custom-format archive for isolated restore')
    parser.add_argument('--archive-sha256', help='Independently recorded lowercase SHA256')
    parser.add_argument('--isolated-restore', action='store_true', help='Attest dedicated offline restore target and exclusive window')
    parser.add_argument('--source-pg15-confirmed', action='store_true', help='Independent PostgreSQL 15 compatibility evidence for older manifests')
    parser.add_argument('--backup-phase', choices=('operational', 'pre-upgrade'), default='operational')
    parser.add_argument('--candidate-image', help='Approved version and immutable digest for upgrade planning')
    parser.add_argument('--change-ref', help='External maintenance approval reference')
    parser.add_argument('--qualification-ref', help='External candidate compatibility qualification reference')
    parser.add_argument('--prepare-upgrade', action='store_true', help='Verify current runtime and back up; never start candidate')
    parser.add_argument('--maintenance-reviewed', action='store_true', help='Attest prior reviewed dry-run and exclusive window')
    parser.add_argument('--reset-volume', help='Exact dedicated disposable PostgreSQL volume')
    parser.add_argument('--disposable-reset', action='store_true', help='Attest target is a disposable LOCAL laboratory')
    args = parser.parse_args(argv)
    try:
        require(
            not args.resume_permanent_admin_id
            or args.operation == 'initialize',
            'Resume identity is only applicable to initialize'
        )
        require(args.operation != 'reset' or args.environment == 'local', 'Reset forbidden outside LOCAL')
        from keycloak_lifecycle import LIFECYCLE, execute, Uncertain
        if args.operation in ('upgrade', 'rollback', 'reset'):
            from keycloak_maintenance import validate_args, execute as maintenance_execute
            validate_args(args)
            cfg = load_config(args.config, args.environment)
            try:
                return maintenance_execute(cfg, args)
            except Uncertain as exc:
                print('UNCERTAIN: ' + str(exc), file=sys.stderr)
                return 4
        require(not any((args.candidate_image, args.change_ref, args.qualification_ref,
                         args.prepare_upgrade, args.maintenance_reviewed, args.reset_volume,
                         args.disposable_reset)), 'Maintenance options not applicable')
        if args.operation in ('backup', 'restore'):
            # Reject incomplete or unauthorized recovery requests before loading
            # external configuration. The recovery module repeats target checks.
            require(args.environment == 'local', 'Recovery only supported in LOCAL')
            require(args.env_file and args.backup_dir, 'External dotenv and restricted backup directory required')
            require(bool(args.native_db_config) != bool(args.postgres_container_id),
                    'Choose exactly one database strategy')
            require(not args.postgres_container_id or re.fullmatch(r'[a-f0-9]{64}', args.postgres_container_id),
                    'Full PostgreSQL container ID required')
            require(not any((args.deploy, args.final_env_file, args.master_id, args.bootstrap_id, args.bootstrap_user)),
                    'Initialization options not applicable')
            require(args.dry_run or args.confirm, 'Explicit project confirmation required')
            if args.operation == 'backup':
                require(args.container_id and re.fullmatch(r'[a-f0-9]{64}', args.container_id)
                        and not any((args.archive, args.archive_sha256, args.isolated_restore, args.source_pg15_confirmed)),
                        'Backup requires exact Keycloak ID; restore options forbidden')
            else:
                require(not args.container_id and args.archive and args.archive_sha256
                        and re.fullmatch(r'[a-f0-9]{64}', args.archive_sha256)
                        and args.isolated_restore and args.backup_phase == 'operational',
                        'Restore requires archive, SHA256 and explicit isolated restore attestation')
            from keycloak_recovery import execute as recovery_execute
            cfg = load_config(args.config, args.environment)
            try:
                return recovery_execute(cfg, args)
            except Uncertain as exc:
                print('UNCERTAIN: ' + str(exc), file=sys.stderr)
                return 4
        require(not any((args.archive, args.archive_sha256, args.isolated_restore, args.source_pg15_confirmed))
                and args.backup_phase == 'operational', 'Recovery options require backup or restore')
        if args.deploy or args.native_db_config or args.operation == 'initialize' and args.final_env_file:
            from keycloak_installation import execute as industrial_execute
            cfg = load_config(args.config, args.environment)
            try:
                return industrial_execute(cfg, args)
            except Uncertain as exc:
                print('UNCERTAIN: ' + str(exc), file=sys.stderr)
                return 4
        require(not any((args.final_env_file, args.backup_dir, args.master_id,
                         args.bootstrap_id, args.bootstrap_user)), 'Initialization options require initialize')
        require(args.operation == 'verify' or args.operation in LIFECYCLE, 'Operation not implemented in this release; no action performed')
        cfg = load_config(args.config, args.environment)
        if args.operation in LIFECYCLE:
            try:
                return execute(cfg, args)
            except Uncertain as exc:
                print('UNCERTAIN: ' + str(exc), file=sys.stderr)
                return 4
        require(not any((args.env_file, args.container_id, args.postgres_container_id, args.confirm)), 'Lifecycle options not applicable to verify')
        if args.dry_run:
            print('PLAN_ONLY: configuration and CA load validated; no Docker or network request performed')
            print('PLAN: check Docker target and health, direct and canonical TLS/OIDC/JWKS, canonical path denial')
            if args.environment != 'local':
                print('BLOCKED for live execution: remote qualification not implemented')
            return 0
        require(args.environment == 'local', 'Live remote verification not implemented or authorized')
        verify_docker(cfg)
        verify_http(cfg)
        print('NOT_RUN: PostgreSQL identity/TLS, Caddy service state, admin login/privileges, token signature, backup, backend and remote isolation')
        print('VERIFIED: initial read-only verification scope only')
        return 0
    except Failed as exc:
        print('FAILED: ' + str(exc), file=sys.stderr)
        return 3
    except Blocked as exc:
        print('BLOCKED: ' + str(exc), file=sys.stderr)
        return 2
    except KeyboardInterrupt:
        print('BLOCKED: interrupted', file=sys.stderr)
        return 2
    except Exception:
        # Never emit subprocess output, HTTP bodies, paths, secrets or traceback.
        print('BLOCKED: configuration, TLS, communication or representation error', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.modules['keycloak_ops'] = sys.modules[__name__]
    sys.exit(main())
