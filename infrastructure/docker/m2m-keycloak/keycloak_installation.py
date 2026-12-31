"""Common guarded orchestration across deployment environments.

Docker and native PostgreSQL are external, never created/stopped/deleted here.
Secrets are supplied by protected dotenv and interactive scripts, not CLI args.
"""
import argparse
import copy
import datetime
import getpass
import hashlib
import hmac
import ipaddress
import json
import os
from pathlib import Path
import re
import socket
import ssl
import subprocess
import sys
from urllib.parse import urlsplit
from uuid import UUID, uuid4

import keycloak_ops as ops
import keycloak_lifecycle as life

BOOTSTRAP = ('KC_BOOTSTRAP_ADMIN_USERNAME', 'KC_BOOTSTRAP_ADMIN_PASSWORD')
PERMANENT = 'sixpay-iam-admin'
CLIENT = 'sixpay-m2m-admin'
PG_CA = '/opt/keycloak/conf/kci-pg-ca.pem'
PG_PROBE_CA = '/run/kci-pg-ca.pem'
JDBC_TLS = '?sslmode=verify-full&sslrootcert=' + PG_CA
SCOPES = {'payment.confirmation.read', 'payment.confirmation.resend',
          'payment.confirmation.verify', 'payment.initiate', 'payment.read'}
PRIVATE_V4 = tuple(ipaddress.ip_network(x) for x in ('10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16'))


def uuid(value):
    try:
        return isinstance(value, str) and str(UUID(value)) == value
    except (TypeError, ValueError, AttributeError):
        return False


def full_id(value):
    return isinstance(value, str) and re.fullmatch(r'[a-f0-9]{64}', value) is not None


def load_native(filename):
    path = ops.external_file(filename)
    ops.require(path.stat().st_size <= 65536, 'Native database configuration too large')
    with path.open(encoding='utf-8-sig') as f:
        native = json.load(f, object_pairs_hook=ops.unique_object)
    ops.require(isinstance(native, dict) and set(native) == {'host', 'address', 'port', 'ca_file', 'approval_ref'},
                'Exact native database fields required')
    host = native['host']
    ops.require(isinstance(host, str) and '.' in host and len(host) <= 253 and
                all(re.fullmatch(r'[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?', x) for x in host.split('.')) and
                not re.fullmatch(r'[0-9.]+', host), 'Native PostgreSQL DNS hostname required')
    address = ipaddress.ip_address(native['address'])
    ops.require(address.version == 4 and str(address) == native['address'] and
                any(address in n for n in PRIVATE_V4), 'Exact RFC1918 PostgreSQL address required')
    ops.require(type(native['port']) is int and 1 <= native['port'] <= 65535 and
                isinstance(native['approval_ref'], str) and
                re.fullmatch(r'[A-Za-z0-9_.:/-]{1,120}', native['approval_ref']),
                'Native database approval reference and explicit port required')
    native['ca_file'] = str(ops.external_file(native['ca_file']))
    ssl.create_default_context(cafile=native['ca_file'])
    return native


def docker_call(cfg, args, *, timeout=60, stdout=subprocess.PIPE, stdin=None):
    """Never print resolved configuration, credentials or raw command output."""
    return subprocess.run(['docker', '--context', cfg['docker_context'], *args],
                          cwd=ops.ROOT, env=life.command_env(), shell=False,
                          stdin=stdin, stdout=stdout, stderr=subprocess.DEVNULL, timeout=timeout)


def read(cfg, args, timeout=60):
    result = docker_call(cfg, args, timeout=timeout)
    ops.require(result.returncode == 0 and len(result.stdout) <= 200000, 'Docker probe failed')
    return result.stdout.decode('utf-8').strip()


def native_guard(cfg, native, keycloak_id=None):
    life.context(cfg)
    net = cfg['compose_project'] + '-pg-net'
    raw = ops.docker(cfg, 'network', 'inspect', '--format', '{{json .}}', net)
    model = json.loads(raw)
    ops.require(model.get('Name') == net and model.get('Driver') == 'bridge' and
                model.get('Scope') == 'local' and model.get('Internal') is False,
                'Native PostgreSQL requires an approved dedicated egress bridge')
    peers = model.get('Containers') or {}
    ops.require(set(peers).issubset({keycloak_id} if keycloak_id else set()),
                'Unexpected active peer on native database egress network')
    # The endpoint is pinned explicitly in both libpq and JVM /etc/hosts.
    # A change of endpoint requires a new reviewed config; never discover a DB by name alone.


def storage_guard(cfg, args, native, keycloak_id=None, running=True):
    ops.require_native_strategy(cfg, native)
    if native:
        native_guard(cfg, native, keycloak_id)
    else:
        life.pg_guard(cfg, args.postgres_container_id, running=running, keycloak_id=keycloak_id)


def extra_hosts_match(value, native):
    host, address = native['host'], native['address']
    return value in ({host: address}, {host: [address]}, [host + '=' + address], [host + ':' + address])


def same_path(a, b):
    return Path(a).resolve() == Path(b).resolve()


def ca_mount(mounts, target, native, runtime=False):
    if runtime:
        selected = [m for m in mounts if m.get('Destination') == target]
        return len(selected) == 1 and selected[0].get('Type') == 'bind' and selected[0].get('RW') is False and same_path(selected[0]['Source'], native['ca_file'])
    selected = [m for m in mounts if m.get('target') == target]
    return len(selected) == 1 and selected[0].get('type') == 'bind' and selected[0].get('read_only') is True and same_path(selected[0]['source'], native['ca_file'])


def native_env(native, e):
    ops.require(not any(k.startswith(('KC_DB_URL_FULL_', 'KC_DB_TLS_')) for k in e) and
                e.get('KC_DB_URL_HOST') == native['host'] and
                str(e.get('KC_DB_URL_PORT')) == str(native['port']) and
                e.get('KC_DB_URL_PROPERTIES') == JDBC_TLS and
                not any(k in e for k in ('KC_DB_URL', 'KC_DB_URL_FULL', 'KC_DB_TLS_MODE',
                                         'KC_DB_TLS_TRUST_STORE_FILE', 'JAVA_OPTS_APPEND')),
                'Native JDBC endpoint or TLS policy mismatch')


def native_model(cfg, native, kc, pg):
    native_env(native, kc['environment'])
    pe = pg['environment']
    ops.require(pe.get('PGHOSTADDR') == native['address'] and pe.get('PGSSLMODE') == 'verify-full' and
                pe.get('PGSSLROOTCERT') == PG_PROBE_CA and
                extra_hosts_match(kc.get('extra_hosts'), native) and
                ca_mount(kc['volumes'], PG_CA, native) and
                ca_mount(pg.get('volumes', []), PG_PROBE_CA, native) and len(pg['volumes']) == 1,
                'Native PostgreSQL TLS or exact endpoint binding mismatch')


def native_runtime(cfg, native, cid, env, mounts):
    native_env(native, env)
    hosts = json.loads(ops.docker(cfg, 'inspect', '--format', '{{json .HostConfig.ExtraHosts}}', cid))
    ops.require(extra_hosts_match(hosts, native) and ca_mount(mounts, PG_CA, native, runtime=True),
                'Native runtime PostgreSQL binding mismatch')


def project_ids(cfg, service=None):
    args = ['ps', '-a', '--no-trunc', '--filter', 'label=com.docker.compose.project=' + cfg['compose_project']]
    if service:
        args.extend(('--filter', 'label=com.docker.compose.service=' + service))
    return ops.docker(cfg, *args, '--format', '{{.ID}}').splitlines()


def validate_tls_pair(cfg, model):
    """Offline TLS handshake validates chain, validity and direct DNS/IP SAN."""
    mounts = {m['target']: m['source'] for m in model['services']['keycloak']['volumes']}
    server_ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    server_ctx.load_cert_chain(str(ops.external_file(mounts['/opt/keycloak/conf/kci-server.crt'])),
                               str(ops.external_file(mounts['/opt/keycloak/conf/kci-server.key'])),
                               password=lambda: '')
    client_ctx = ssl.create_default_context(cafile=cfg['ca_file'])
    ci, co, si, so = (ssl.MemoryBIO() for _ in range(4))
    client = client_ctx.wrap_bio(ci, co, server_hostname=urlsplit(cfg['direct_origin']).hostname)
    server = server_ctx.wrap_bio(si, so, server_side=True)
    completed = set()
    for _ in range(32):
        for label, tls, outgoing, peer in (('client', client, co, si), ('server', server, so, ci)):
            if label not in completed:
                try:
                    tls.do_handshake()
                    completed.add(label)
                except (ssl.SSLWantReadError, ssl.SSLWantWriteError):
                    pass
            if outgoing.pending:
                peer.write(outgoing.read())
        if len(completed) == 2:
            return
    raise ops.Blocked('Offline server certificate handshake did not complete')


def tls_preflight(cfg, compose, native, model):
    validate_tls_pair(cfg, model)
    script = ('test "$(id -u)" != 0 && test -s /opt/keycloak/conf/kci-server.crt && '
              'test -r /opt/keycloak/conf/kci-server.crt && test -s /opt/keycloak/conf/kci-server.key && '
              'test -r /opt/keycloak/conf/kci-server.key')
    if native:
        script += ' && test -s ' + PG_CA + ' && test -r ' + PG_CA
    read(cfg, compose + ['run', '--rm', '-T', '--no-deps', '--pull', 'never',
                         '--entrypoint', '/bin/bash', 'keycloak', '-ec', script], timeout=90)
    print('PASS: TLS certificate chain/hostname and files readable by actual non-root Keycloak identity')


def pg_command(compose, binary, *args):
    return compose + ['run', '--rm', '-T', '--no-deps', '--pull', 'never',
                      '--entrypoint', binary, 'postgres-ready', *args]


def readiness(cfg, compose, native):
    read(cfg, compose + ['run', '--rm', '-T', '--no-deps', '--pull', 'never', 'postgres-ready'], timeout=240)
    if native:
        sql = ("SELECT coalesce((SELECT ssl FROM pg_stat_ssl WHERE pid=pg_backend_pid()),false) "
               "AND inet_server_addr() = '" + native['address'] + "'::inet "
               'AND inet_server_port() = ' + str(native['port']))
        ops.require(read(cfg, pg_command(compose, 'psql', '-X', '-w', '-Atq', '-v', 'ON_ERROR_STOP=1', '-c', sql)) == 't',
                    'Native PostgreSQL TLS/endpoint proof failed')
        print('PASS: native PostgreSQL exact private address and verify-full probe')
    if ops.native_profile(cfg):
        from keycloak_recovery import pg_version
        pg_version(cfg, compose)
    print('PASS: actual IAM database authentication and privilege readiness')


def require_empty_db(cfg, compose):
    # A fresh install must never adopt an existing Keycloak schema or a business schema.
    sql = ("SELECT NOT EXISTS (SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace "
           "WHERE n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname NOT LIKE 'pg_toast%' "
           "AND n.nspname NOT LIKE 'pg_temp_%') AND NOT EXISTS (SELECT 1 FROM pg_namespace "
           "WHERE nspname NOT IN ('public','pg_catalog','information_schema','pg_toast') "
           "AND nspname NOT LIKE 'pg_temp_%' AND nspname NOT LIKE 'pg_toast_temp_%')")
    ops.require(read(cfg, pg_command(compose, 'psql', '-X', '-w', '-Atq', '-v', 'ON_ERROR_STOP=1', '-c', sql)) == 't',
                'Fresh installation requires empty dedicated IAM database')


def ingress_before(cfg):
    public = ops.http_reader(cfg, cfg['issuer_origin'])
    for path in ('/admin/', '/admin/realms', '/health/ready', '/metrics'):
        ops.check(public(path)[0] == 403, 'Canonical Caddy protected path check failed')
    ops.check(public('/realms/sixpay-m2m/.well-known/openid-configuration')[0] == 502,
              'Fresh installation requires absent upstream behind validated Caddy')
    # Bind check is host-local only; Compose still enforces publication at runtime.
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
        sock.bind(('127.0.0.1', urlsplit(cfg['direct_origin']).port))
    print('PASS: canonical Caddy TLS and protected routes; direct port available')


def master_verify(cfg, expected=None):
    if cfg['environment'] == 'local':
        ops.verify_docker(cfg)
    else:
        ops.verify_docker(cfg, expected)
    expected = cfg['issuer_origin'] + '/realms/master'
    path = '/realms/master/.well-known/openid-configuration'
    keypath = '/realms/master/protocol/openid-connect/certs'
    keys = []
    for origin in (cfg['direct_origin'], cfg['issuer_origin']):
        get = ops.http_reader(cfg, origin)
        status, raw = get(path)
        ops.check(status == 200, 'Master discovery unavailable')
        meta = json.loads(raw)
        ops.check(meta.get('issuer') == expected and meta.get('token_endpoint') == expected + '/protocol/openid-connect/token' and
                  meta.get('jwks_uri') == expected + '/protocol/openid-connect/certs', 'Master canonical metadata mismatch')
        status, raw = get(keypath)
        ops.check(status == 200, 'Master JWKS unavailable')
        signing = {tuple(k[x] for x in ('kid', 'n', 'e')) for k in json.loads(raw)['keys']
                   if k.get('kty') == 'RSA' and k.get('alg') == 'RS256' and k.get('use') == 'sig' and
                   all(isinstance(k.get(x), str) and k[x] for x in ('kid','n','e'))}
        ops.check(bool(signing), 'Master RS256 signing key missing')
        keys.append(signing)
    ops.check(keys[0] == keys[1], 'Master signing keys differ')
    public = ops.http_reader(cfg, cfg['issuer_origin'])
    for path in ('/admin/', '/admin/realms', '/health/ready', '/metrics'):
        ops.check(public(path)[0] == 403, 'Canonical protected path exposed')
    print('PASS: fresh master TLS, discovery, JWKS and canonical path denial')


def require_bootstrap(model, name=None):
    e = model['services']['keycloak']['environment']
    user = e.get(BOOTSTRAP[0])
    ops.require(isinstance(user, str) and re.fullmatch(r'[a-zA-Z0-9_.-]{1,80}', user) and
                user not in (PERMANENT, CLIENT) and (name is None or user == name) and
                isinstance(e.get(BOOTSTRAP[1]), str) and bool(e[BOOTSTRAP[1]]),
                'Fresh bootstrap credentials required')


def verify_model_pair(initial, final):
    left, right = copy.deepcopy(initial), copy.deepcopy(final)
    a = left['services']['keycloak']['environment']
    b = right['services']['keycloak']['environment']
    ops.require(all(b.get(k) is None for k in BOOTSTRAP), 'Final dotenv must not supply bootstrap credentials')
    for e in (a, b):
        for k in BOOTSTRAP:
            e.pop(k, None)
    ops.require(left == right, 'Final Compose model must differ only by bootstrap credential removal')


def runtime_env(cfg, cid):
    items = json.loads(ops.docker(cfg, 'inspect', '--format', '{{json .Config.Env}}', cid))
    return life.parse_runtime_env(items)


def match_runtime(cfg, cid, model, bootstrap):
    e = runtime_env(cfg, cid)
    wanted = model['services']['keycloak']['environment']
    for k, v in wanted.items():
        if v is None:
            ops.require(k not in e, 'Unset configuration present in runtime')
        else:
            ops.require(e.get(k) == str(v), 'Runtime and selected Compose environment differ')
    ops.require(bootstrap or not any(k in e for k in BOOTSTRAP), 'Bootstrap credentials still present in runtime')
    mounts = json.loads(ops.docker(cfg, 'inspect', '--format', '{{json .Mounts}}', cid))
    expected = {m['target']: m['source'] for m in model['services']['keycloak']['volumes']}
    ops.require(len(mounts) == len(expected) and all(m.get('Destination') in expected and
                m.get('RW') is False and m.get('Type') == 'bind' and
                same_path(m['Source'], expected[m['Destination']]) for m in mounts), 'Runtime mount differs from Compose model')
    actual = ops.docker(cfg, 'inspect', '--format', '{{.Image}}', cid)
    tag = ops.docker(cfg, 'image', 'inspect', '--format', '{{.Id}}', ops.keycloak_image(cfg))
    ops.require(actual == tag and actual.startswith('sha256:'), 'Runtime image differs from local qualified tag')
    return e


def fingerprint(path):
    h = hashlib.sha256()
    with path.open('rb') as stream:
        for part in iter(lambda: stream.read(1024 * 1024), b''):
            h.update(part)
    return h.hexdigest()


def protected_dir(value):
    path = Path(value)
    ops.require(path.is_absolute() and not path.is_symlink(), 'Absolute restricted backup directory required')
    path = path.resolve(strict=True)
    ops.require(path.is_dir() and not path.is_relative_to(ops.REPO.resolve()), 'Backup directory must exist outside Git')
    if os.name != 'nt':
        ops.require(path.stat().st_uid == os.geteuid() and path.stat().st_mode & 0o077 == 0,
                    'Backup directory must be owned by operator and mode 0700 or stricter')
    return path


def exclusive_file(path):
    return os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), 'wb')


def backup(cfg, compose, directory, phase):
    # A binary stream, no PowerShell redirection and no credentials in command arguments.
    version = None
    if ops.native_profile(cfg) and phase not in ('operational', 'pre-upgrade'):
        from keycloak_recovery import pg_version
        version = pg_version(cfg, compose)
    stamp = datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%SZ')
    file = directory / (cfg['compose_project'] + '-' + phase + '-' + stamp + '-' + uuid4().hex[:8] + '.dump')
    partial = file.with_suffix('.dump.partial')
    with exclusive_file(partial) as out:
        result = docker_call(cfg, pg_command(compose, 'pg_dump', '-Fc', '-w'), timeout=600, stdout=out)
        out.flush(); os.fsync(out.fileno())
    ops.require(result.returncode == 0 and partial.stat().st_size > 0, 'Database dump failed; partial archive retained')
    with partial.open('rb') as archive:
        result = docker_call(cfg, ['run', '--rm', '-i', '--pull', 'never', '--network', 'none',
                                   '--entrypoint', 'pg_restore', ops.pg_image(cfg), '--list'],
                             timeout=120, stdin=archive, stdout=subprocess.DEVNULL)
    ops.require(result.returncode == 0, 'Archive catalog check failed; partial archive retained')
    checksum = fingerprint(partial)
    ops.require(not file.exists(), 'Backup destination already exists')
    partial.rename(file)
    ops.require(fingerprint(file) == checksum, 'Backup integrity check failed')
    with exclusive_file(file.with_suffix('.dump.json')) as stream:
        stream.write((json.dumps({'project': cfg['compose_project'], 'environment': cfg['environment'],
                                  'phase': phase, 'utc': stamp, 'image': ops.keycloak_image(cfg),
                                  'database': ops.database(cfg), 'size': file.stat().st_size,
                                  'sha256': checksum, 'archive_catalog': 'verified',
                                  'restore': 'NOT_RUN', 'encryption_offsite': 'NOT_RUN'}, indent=2) + '\n').encode())
        stream.flush(); os.fsync(stream.fileno())
    if version is not None:
        with exclusive_file(file.with_suffix('.dump.evidence.json')) as stream:
            stream.write((json.dumps({'sha256': checksum, 'postgres_version_num': version,
                                      'status': 'LOCAL_ARCHIVE_VERIFIED', 'offsite': 'NOT_RUN'}, indent=2) + '\n').encode())
            stream.flush(); os.fsync(stream.fileno())
    print('PASS: local backup, archive catalog and SHA256 (' + phase + ')')
    return file


def child(cfg, name, arguments):
    result = subprocess.run([sys.executable, str(ops.ROOT / 'scripts' / name), *arguments],
                            cwd=ops.ROOT, env=life.command_env(), shell=False)
    ops.require(result.returncode == 0, 'IAM script failed; inspect state before resuming')


def target_cli_args(cfg):
    if cfg['environment'] == 'local':
        return []
    result = ['--on-host-direct', '--approval-ref', cfg['approval_ref']]
    if ops.direct_loopback(cfg):
        result.append('--direct-loopback')
    for address in cfg['allowed_addresses']:
        result += ['--allowed-address', address]
    return result


def apply_flags(cfg, args):
    flags = ['--apply']
    if cfg['environment'] != 'local':
        ops.require(getattr(args, 'dry_run_confirmed', False), 'Prior successful dry-run attestation required')
        flags.append('--dry-run-confirmed')
    return flags


def human_args(cfg, args, operator):
    return ['--environment', cfg['environment'], '--base-url', cfg['direct_origin'], '--issuer-origin',
            cfg['issuer_origin'], '--ca-file', cfg['ca_file'], '--target-master-id', args.master_id,
            '--operator', operator, '--iam-user', PERMANENT] + target_cli_args(cfg)


def iam_args(cfg, args):
    return ['--environment', cfg['environment'], '--base-url', cfg['direct_origin'], '--issuer-origin',
            cfg['issuer_origin'], '--ca-file', cfg['ca_file'], '--operator', PERMANENT,
            '--realm', ops.REALM, '--master-id', args.master_id, '--client-id', CLIENT] + target_cli_args(cfg)


def login(cfg, args, name, password):
    # Reuse the existing authenticated read-only client and target policy.
    sys.path.insert(0, str(ops.ROOT / 'scripts'))
    import bootstrap_keycloak as k
    import iam_target
    iam_target.configure(argparse.Namespace(environment=cfg['environment'], base_url=cfg['direct_origin'],
                            issuer_origin=cfg['issuer_origin'], ca_file=cfg['ca_file'],
                            allowed_address=cfg.get('allowed_addresses', []),
                            approval_ref=cfg.get('approval_ref'), target_master_id=args.master_id,
                            on_host_direct=cfg['environment'] != 'local', direct_loopback=ops.direct_loopback(cfg)), 'verify')
    return k, k.API(cfg['direct_origin'], cfg['ca_file'], readonly=True).login(name, password)


def validate_resume_identity(permanent, expected, bootstrap_id):
    if not expected:
        ops.require(
            permanent is None,
            'Permanent administrator already exists; '
            'explicit controlled resume required'
        )
        return

    ops.require(
        uuid(expected) and expected != bootstrap_id,
        'Invalid permanent administrator resume identity'
    )
    ops.require(
        permanent is not None
        and permanent.get('id') == expected
        and permanent.get('username') == PERMANENT,
        'Existing permanent administrator identity mismatch'
    )


def verify_resume_admin(cfg, args):
    password = getpass.getpass(
        'Existing password for ' + PERMANENT + ': '
    )
    try:
        k, api = login(cfg, args, PERMANENT, password)
        permanent = k.exact(
            api, '/admin/realms/master/users',
            'username', PERMANENT
        )
        validate_resume_identity(
            permanent,
            args.resume_permanent_admin_id,
            args.bootstrap_id
        )
        k.verify_human(api, permanent)
    finally:
        password = None

    print('PASS: existing permanent administrator verified for resume')


def check_fresh_identity(cfg, args):
    password = getpass.getpass('Bootstrap password for read-only target identity check: ')
    try:
        k, api = login(cfg, args, args.bootstrap_user, password)
        old = k.exact(api, '/admin/realms/master/users', 'username', args.bootstrap_user)
        ops.require(old is not None and old['id'] == args.bootstrap_id and k.temporary(api.get(k.user_path(old))),
                    'Bootstrap identity or temporary marker mismatch')
        permanent = k.exact(
            api, '/admin/realms/master/users',
            'username', PERMANENT
        )
        expected = getattr(
            args, 'resume_permanent_admin_id', None
        )

        validate_resume_identity(
            permanent, expected, args.bootstrap_id
        )

        if expected:
            k.verify_human(api, permanent)
        realms = api.get('/admin/realms')
        ops.require(isinstance(realms, list) and len(realms) == 1 and realms[0].get('realm') == 'master' and
                    realms[0].get('id') == args.master_id, 'Initialization requires fresh master-only installation')
    finally:
        password = None


def inventory(cfg, args, password, retired):
    k, api = login(cfg, args, PERMANENT, password)
    root = '/admin/realms/' + ops.REALM
    human = k.exact(api, '/admin/realms/master/users', 'username', PERMANENT)
    ops.require(human is not None, 'Permanent administrator missing')
    k.verify_human(api, human)
    old = k.exact(api, '/admin/realms/master/users', 'username', args.bootstrap_user)
    if retired:
        ops.require(old is None, 'Retired bootstrap still present')
    else:
        ops.require(old is not None and old['id'] == args.bootstrap_id and k.temporary(api.get(k.user_path(old))),
                    'Bootstrap identity changed')
    realm = api.get(root)
    client = k.exact(api, root + '/clients', 'clientId', CLIENT)
    ops.require(client is not None, 'Administrative client absent')
    client_id = client['id']
    ops.require(uuid(client_id), 'Unexpected administrative client UUID')
    path = root + '/clients/' + client_id
    service = api.get(path + '/service-account-user')
    rows = api.get(root + '/client-scopes')
    scopes = {s['name']: s['id'] for s in rows if s.get('name') in SCOPES}
    ids = {'master': args.master_id, 'human': human['id'], 'realm': realm['id'],
           'client': client_id, 'service': service['id'], **scopes}
    ops.require(set(scopes) == SCOPES and all(uuid(x) for x in ids.values()), 'Incomplete IAM identity inventory')
    secret = api.get(path + '/client-secret').get('value')
    ops.require(isinstance(secret, str) and bool(secret), 'Administrative credential unavailable')
    # Keep only a transient digest for continuity; no digest or secret is emitted/persisted.
    digest = hashlib.sha256(secret.encode()).digest()
    api.token = None
    return ids, digest


def install(cfg, args, env_file, native):
    ops.require(not project_ids(cfg, 'keycloak'), 'Existing Keycloak target; installation never adopts or recreates')
    source_hash = fingerprint(env_file)
    compose, model = life.prepare(cfg, env_file, native)
    if not args.deploy:
        print('PREPARED: target configuration checked; no container created')
        return 0
    require_bootstrap(model)
    ingress_before(cfg)
    tls_preflight(cfg, compose, native, model)
    readiness(cfg, compose, native)
    require_empty_db(cfg, compose)
    storage_guard(cfg, args, native)
    ops.require(not project_ids(cfg, 'keycloak'), 'Target appeared during preflight')
    ops.require(fingerprint(env_file) == source_hash, 'Dotenv changed during preflight')
    try:
        life.run(cfg, 'install', compose + ['up', '-d', '--no-deps', '--no-recreate', '--pull', 'never',
                                             '--wait', '--wait-timeout', '420', 'keycloak'], timeout=480)
        ids = project_ids(cfg, 'keycloak')
        ops.require(len(ids) == 1 and full_id(ids[0]), 'Unique installed Keycloak not found')
        cid = ids[0]
        storage_guard(cfg, args, native, cid)
        ops.check(life.target(cfg, cid, preparing=True, native=native) == ('running', 'healthy'), 'Installed target not healthy')
        match_runtime(cfg, cid, model, True)
        if cfg['environment'] == 'local':
            master_verify(cfg)
        else:
            master_verify(cfg, cid)
    except (Exception, KeyboardInterrupt):
        raise life.Uncertain('Installation attempted; inspect target and database before retry') from None
    print('INSTALLED: fresh Keycloak healthy; master realm verified; container ID=' + cid)
    print('NOT_RUN: initialize, production admission, backup restore and partner runtime proof')
    return 0


def initialize(cfg, args, env_file, final_env, directory, native):
    cid = args.container_id
    ops.require(sys.stdin.isatty(), 'Interactive terminal required for IAM initialization')
    ops.check(life.target(cfg, cid, preparing=True, native=native) == ('running', 'healthy'), 'Fresh target must be healthy')
    compose, model = life.prepare(cfg, env_file, native)
    final_compose, final_model = life.prepare(cfg, final_env, native)
    require_bootstrap(model, args.bootstrap_user)
    verify_model_pair(model, final_model)
    match_runtime(cfg, cid, model, True)
    original_hash, final_hash = fingerprint(env_file), fingerprint(final_env)
    tls_preflight(cfg, final_compose, native, final_model)
    readiness(cfg, compose, native)
    check_fresh_identity(cfg, args)
    resuming = bool(
        getattr(args, 'resume_permanent_admin_id', None)
    )
    if resuming:
        verify_resume_admin(cfg, args)
    ops.require(input('Confirm restricted backup directory and exclusive operator window; type INITIALIZE ' + cfg['compose_project'] + ': ') ==
                'INITIALIZE ' + cfg['compose_project'], 'Initialization confirmation failed')
    backup(cfg, compose, directory, 'pre-iam')
    ops.require(fingerprint(env_file) == original_hash and fingerprint(final_env) == final_hash,
                'Dotenv changed before IAM mutation')
    password = None
    try:
        if resuming:
            print(
                'RESUME: permanent administrator creation skipped; '
                'existing identity preserved'
            )
        else:
            child(cfg, 'bootstrap_keycloak.py',
                  human_args(cfg, args, args.bootstrap_user)
                  + apply_flags(cfg, args))
        child(cfg, 'bootstrap_keycloak.py', human_args(cfg, args, PERMANENT) + ['--verify'])
        child(cfg, 'bootstrap_iam.py', iam_args(cfg, args) + ['--expect-absent'] + apply_flags(cfg, args))
        password = getpass.getpass('Permanent administrator password for continuity checks: ')
        before, secret_before = inventory(cfg, args, password, retired=False)
        child(cfg, 'bootstrap_iam.py', iam_args(cfg, args) + ['--realm-id', before['realm'], '--verify'])
        backup(cfg, compose, directory, 'pre-retirement')
        ops.require(fingerprint(env_file) == original_hash and fingerprint(final_env) == final_hash,
                    'Dotenv changed during initialization')
        # Recheck the selected model without re-pulling or exposing any credentials.
        _, current_final = life.prepare(cfg, final_env, native)
        ops.require(current_final == final_model, 'Final Compose model changed during initialization')
        storage_guard(cfg, args, native, cid)
        match_runtime(cfg, cid, model, True)
        child(cfg, 'bootstrap_keycloak.py', human_args(cfg, args, PERMANENT) +
              ['--retire-bootstrap', args.bootstrap_user, '--bootstrap-id', args.bootstrap_id] + apply_flags(cfg, args))
        ops.require(fingerprint(final_env) == final_hash and project_ids(cfg, 'keycloak') == [cid],
                    'Final target or dotenv changed after retirement')
        life.run(cfg, 'initialize', final_compose + ['up', '-d', '--no-deps', '--force-recreate', '--pull', 'never',
                                                       '--wait', '--wait-timeout', '420', 'keycloak'], timeout=480)
        ids = project_ids(cfg, 'keycloak')
        ops.require(len(ids) == 1 and full_id(ids[0]) and ids[0] != cid, 'Runtime recreation not demonstrated')
        new = ids[0]
        storage_guard(cfg, args, native, new)
        ops.check(life.target(cfg, new, native=native) == ('running', 'healthy'), 'Final runtime not healthy')
        match_runtime(cfg, new, final_model, False)
        if cfg['environment'] == 'local':
            ops.verify_docker(cfg)
        else:
            ops.verify_docker(cfg, new)
        ops.verify_http(cfg)
        after, secret_after = inventory(cfg, args, password, retired=True)
        ops.check(before == after and hmac.compare_digest(secret_before, secret_after), 'IAM identity or secret continuity mismatch')
        child(cfg, 'bootstrap_iam.py', iam_args(cfg, args) + ['--realm-id', before['realm'], '--verify'])
        backup(cfg, final_compose, directory, 'post-initialization')
    except (Exception, KeyboardInterrupt):
        raise life.Uncertain('Initialization attempted; inspect IAM, backups and runtime before any retry') from None
    finally:
        password = None
    print('INITIALIZED: IAM verified; bootstrap retired; identity and credential continuity checked')
    print('NEW CONTAINER ID=' + new)
    print('NOT_RUN: restore, encrypted offsite copy, partner runtime proof and production admission')
    return 0


def execute(cfg, args):
    life.guard(cfg)
    ops.validate_review(cfg, args)
    native = load_native(args.native_db_config) if args.native_db_config else None
    ops.require((native and not args.postgres_container_id) or (not native and full_id(args.postgres_container_id)),
                'Choose exactly one database strategy: full Docker DB ID or native configuration')
    ops.require_native_strategy(cfg, native)
    op = args.operation
    ops.require(op in ('install', 'initialize', 'start', 'stop', 'restart'), 'Industrial operation not supported')
    ops.require(not args.deploy or op == 'install', '--deploy only applies to install')
    resume_id = getattr(
        args, 'resume_permanent_admin_id', None
    )
    ops.require(
        not resume_id or (
            op == 'initialize'
            and uuid(resume_id)
            and resume_id not in (
                args.master_id, args.bootstrap_id
            )
        ),
        'Invalid initialization resume identity'
    )
    init_options = (args.final_env_file, args.backup_dir, args.master_id, args.bootstrap_id, args.bootstrap_user)
    ops.require(op == 'initialize' or not any(init_options), 'Initialization options not applicable')
    env_file = ops.external_file(args.env_file) if args.env_file else None
    if op == 'install':
        ops.require(env_file and not args.container_id, 'Install requires external dotenv and no existing container ID')
    else:
        ops.require(full_id(args.container_id), 'Full Keycloak container ID required')
    if op == 'initialize':
        ops.require(env_file and all(init_options) and uuid(args.master_id) and uuid(args.bootstrap_id) and
                    args.master_id != args.bootstrap_id and re.fullmatch(r'[a-zA-Z0-9_.-]{1,80}', args.bootstrap_user) and
                    args.bootstrap_user not in (PERMANENT, CLIENT), 'Explicit initialization identities and inputs required')
        final_env = ops.external_file(args.final_env_file)
        ops.require(final_env != env_file, 'Separate final bootstrap-free dotenv required')
        directory = protected_dir(args.backup_dir)
    elif op in ('start', 'restart') and (native or cfg['environment'] != 'local'):
        ops.require(env_file is not None, 'Start/restart requires external final dotenv for database readiness')
    elif op != 'install':
        ops.require(env_file is None, 'Dotenv not applicable to this lifecycle operation')
    if args.dry_run:
        print('PLAN_ONLY: offline input validation; no Docker or network request; no files written')
        return 0
    ops.confirm_operation(cfg, args)
    storage_guard(cfg, args, native, args.container_id, running=op != 'stop')
    if op == 'install':
        return install(cfg, args, env_file, native)
    if op == 'initialize':
        return initialize(cfg, args, env_file, final_env, directory, native)
    ops.require(native is not None or cfg['environment'] != 'local', 'Use existing LOCAL Docker lifecycle commands')
    if op in ('start', 'restart'):
        compose, model = life.prepare(cfg, env_file, native)
        life.target(cfg, args.container_id, native=native)
        match_runtime(cfg, args.container_id, model, False)
        readiness(cfg, compose, native)
        storage_guard(cfg, args, native, args.container_id)
    return life.change_state(cfg, args, native=native)
