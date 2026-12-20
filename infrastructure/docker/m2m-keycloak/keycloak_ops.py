"""Guarded operational entry point for explicit deployment environments."""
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


def native_profile(cfg):
    return cfg.get('native_profile') or {}


def keycloak_image(cfg):
    return native_profile(cfg).get('keycloak_image', IMAGE)


def postgres_major(cfg):
    return native_profile(cfg).get('postgres_major', 15)


def pg_image(cfg):
    return 'postgres:' + str(postgres_major(cfg))


def database(cfg):
    return native_profile(cfg).get('database', 'keycloakdb')


def db_user(cfg):
    return native_profile(cfg).get('username', 'keycloak_user')


def direct_loopback(cfg):
    return native_profile(cfg).get('direct_loopback', False)


def require_native_strategy(cfg, native):
    require(not native_profile(cfg) or native is not None,
            'Explicit profile requires native PostgreSQL strategy')


def validate_native_profile(cfg):
    if 'native_profile' not in cfg:
        return
    p = cfg['native_profile']
    require(cfg['environment'] in ('staging', 'production') and isinstance(p, dict) and
            set(p) == {'keycloak_image', 'postgres_major', 'database', 'username', 'direct_loopback'},
            'Exact non-LOCAL native profile fields required')
    require(isinstance(p['keycloak_image'], str) and re.fullmatch(
        r'quay\.io/keycloak/keycloak:26\.[0-9]+\.[0-9]+(?:-[0-9]+)?(?:@sha256:[0-9a-f]{64})?', p['keycloak_image']),
        'Explicit approved Keycloak 26 image required')
    require(type(p['postgres_major']) is int and p['postgres_major'] in (15, 16),
            'Supported native PostgreSQL major: 15 or 16')
    require(all(isinstance(p[k], str) and re.fullmatch(r'[a-z][a-z0-9_]{0,62}', p[k])
                for k in ('database', 'username')) and
            p['database'] not in ('postgres', 'template0', 'template1', 'sixpaydb', 'regional_core_banking') and
            p['username'] not in ('postgres', 'sixpay_app', 'regional_app'), 'Dedicated IAM database and role required')
    require(type(p['direct_loopback']) is bool, 'Explicit boolean loopback policy required')


def load_config(path, environment, repo=REPO):
    file = external_file(path, repo)
    require(file.stat().st_size <= 65536, 'Configuration too large')
    with file.open(encoding='utf-8-sig') as stream:
        cfg = json.load(stream, object_pairs_hook=unique_object)
    require(isinstance(cfg, dict) and set(cfg) in (FIELDS, FIELDS | {'native_profile'}), 'Invalid configuration fields')
    require(cfg['environment'] == environment, 'Environment mismatch')
    validate_native_profile(cfg)
    require(isinstance(cfg['compose_project'], str) and
            re.fullmatch(r'[a-z0-9][a-z0-9_-]{0,79}', cfg['compose_project']), 'Invalid Compose project')
    require(isinstance(cfg['docker_context'], str) and
            re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9_.-]{0,79}', cfg['docker_context']), 'Invalid Docker context')
    origin(cfg['direct_origin'], True)
    origin(cfg['issuer_origin'])
    require(cfg['direct_origin'] != cfg['issuer_origin'], 'Direct and issuer origins must be distinct')
    cfg['ca_file'] = str(external_file(cfg['ca_file'], repo))
    ssl.create_default_context(cafile=cfg['ca_file'])
    import iam_target
    try:
        iam_target.profile_addresses(environment, cfg['allowed_addresses'], cfg['approval_ref'])
        if environment != 'local':
            iam_target.distinct_on_host_origins(cfg['direct_origin'], cfg['issuer_origin'], direct_loopback=direct_loopback(cfg))
    except iam_target.Blocked as exc:
        raise Blocked(str(exc)) from None
    if environment == 'local':
        require(cfg['approval_ref'] is None, 'Remote approval fields forbidden in LOCAL')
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


def validate_review(cfg, args):
    reviewed = getattr(args, 'dry_run_confirmed', False)
    remote = cfg['environment'] != 'local'
    require(not reviewed or (remote and not args.dry_run),
            'Dry-run attestation only applies to live non-LOCAL operations')
    if remote and not args.dry_run:
        require(reviewed, 'Prior successful dry-run attestation required')


def require_host_platform(cfg):
    if cfg['environment'] != 'local':
        require(sys.platform.startswith('linux'), 'Non-LOCAL operations require the Linux deployment host')


def confirm_operation(cfg, args):
    validate_review(cfg, args)
    require(args.confirm == cfg['compose_project'], 'Explicit project confirmation required')
    require_host_platform(cfg)


def docker_context_guard(cfg):
    endpoint = docker(cfg, 'context', 'inspect', cfg['docker_context'], '--format', '{{json .Endpoints.docker}}')
    host = json.loads(endpoint).get('Host')
    allowed = ('unix:///var/run/docker.sock',)
    if cfg.get('environment', 'local') == 'local':
        allowed += ('npipe:////./pipe/docker_engine', 'npipe:////./pipe/dockerDesktopLinuxEngine')
    require(host in allowed, 'Docker context is not an approved local endpoint')


def verify_docker(cfg, expected=None):
    docker_context_guard(cfg)
    flags = ['--no-trunc'] if expected is not None else []
    ids = docker(cfg, 'ps', '-a', *flags, '--filter', 'label=com.docker.compose.project=' + cfg['compose_project'],
                 '--filter', 'label=com.docker.compose.service=keycloak', '--format', '{{.ID}}').splitlines()
    check(len(ids) == 1 and re.fullmatch(r'[a-f0-9]{12,64}', ids[0]), 'Expected exactly one Keycloak container')
    check(expected is None or ids == [expected], 'Exact Keycloak container ID mismatch')
    # Only selected fields; never inspect full container configuration or environment.
    fmt = '{{.State.Status}}\n{{.State.Health.Status}}\n{{.Config.Image}}\n{{json .NetworkSettings.Ports}}\n{{json .Config.Labels}}'
    values = docker(cfg, 'inspect', '--type', 'container', '--format', fmt, ids[0]).splitlines()
    require(len(values) == 5, 'Unexpected Docker inspection representation')
    state, health, image, ports_json, labels_json = values
    labels = json.loads(labels_json)
    check(labels.get('com.docker.compose.project') == cfg['compose_project'] and
          labels.get('com.docker.compose.service') == 'keycloak', 'Container identity mismatch')
    check(state == 'running' and health == 'healthy', 'Keycloak is not running and healthy')
    check(image == keycloak_image(cfg), 'Keycloak image differs from qualified version')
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
    require(value in (cfg['direct_origin'], cfg['issuer_origin']), 'Unconfigured HTTP endpoint')
    base = explicit_port(value)
    env = cfg['environment']
    args = argparse.Namespace(environment=env, base_url=base, issuer_origin=cfg['issuer_origin'],
                              ca_file=cfg['ca_file'], allowed_address=cfg['allowed_addresses'],
                              approval_ref=cfg['approval_ref'], realm=REALM, client_id='sixpay-m2m-admin',
                              direct_loopback=direct_loopback(cfg) and value == cfg['direct_origin'])
    try:
        if env != 'local' and value == cfg['direct_origin']:
            iam_target.configure(args, 'verify', verifier=True, on_host_direct=True)
        else:
            iam_target.configure(args, 'verify', verifier=True)
    except iam_target.Blocked as exc:
        raise Blocked(str(exc)) from None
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
    parser.add_argument('--dry-run-confirmed', action='store_true', help='Attest prior reviewed dry-run for live non-LOCAL operation')
    parser.add_argument('--env-file', help='External Compose dotenv for install preparation')
    parser.add_argument('--container-id', help='Full existing container ID for lifecycle')
    parser.add_argument('--postgres-container-id', help='Full dedicated PostgreSQL container ID')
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
    parser.add_argument('--source-project', help='Independently recorded archive source project for isolated recovery')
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
        require(not args.dry_run_confirmed or (
            args.environment != 'local' and not args.dry_run and
            args.operation in ('install', 'initialize', 'start', 'stop', 'restart', 'backup', 'restore', 'upgrade', 'rollback')),
            'Dry-run attestation not applicable')
        require(not args.source_project or args.operation in ('restore', 'rollback'),
                'Source project only applies to restore or rollback')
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
            from keycloak_recovery import validate_args, execute as recovery_execute
            validate_args(args)
            cfg = load_config(args.config, args.environment)
            try:
                return recovery_execute(cfg, args)
            except Uncertain as exc:
                print('UNCERTAIN: ' + str(exc), file=sys.stderr)
                return 4
        require(not any((args.archive, args.archive_sha256, args.isolated_restore, args.source_pg15_confirmed))
                and args.backup_phase == 'operational', 'Recovery options require backup or restore')
        if (args.deploy or args.native_db_config or args.operation == 'initialize' and args.final_env_file
                or args.environment != 'local' and args.operation in (*LIFECYCLE, 'initialize')):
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
        require(not any((args.env_file, args.postgres_container_id, args.confirm)), 'Lifecycle options not applicable to verify')
        require(not args.container_id or (args.environment != 'local' and
                re.fullmatch(r'[a-f0-9]{64}', args.container_id)), 'Invalid verification container ID')
        if args.dry_run:
            print('PLAN_ONLY: configuration and CA load validated; no Docker or network request performed')
            print('PLAN: check Docker target and health, direct and canonical TLS/OIDC/JWKS, canonical path denial')
            if args.environment != 'local':
                print('LIVE requires exact container ID and Linux deployment host')
            return 0
        if args.environment != 'local':
            require(args.container_id, 'Full Keycloak container ID required for non-LOCAL verification')
            from keycloak_lifecycle import guard
            guard(cfg)
            require_host_platform(cfg)
            verify_docker(cfg, args.container_id)
        else:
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
