"""Guarded lifecycle wrappers; no create/recreate or database administration."""
import ipaddress
import json
import re
import subprocess
import time
import os
import ssl
from urllib.parse import urlsplit
import keycloak_ops as ops

# Importing this module from the CLI must use the same exception types.
LIFECYCLE = ('install', 'start', 'stop', 'restart')
FILES = ('docker-compose.common.yml', 'docker-compose.postgres.yml',
         'docker-compose.production.yml', 'config/kci06/docker-compose.kci06.yml')


def command_env():
    endpoint_overrides = {'DOCKER_HOST', 'DOCKER_CONTEXT', 'DOCKER_TLS',
                          'DOCKER_TLS_VERIFY', 'DOCKER_CERT_PATH', 'DOCKER_API_VERSION'}
    return {k: v for k, v in os.environ.items() if not k.upper().startswith(
        ('COMPOSE_', 'KEYCLOAK_', 'KC_')) and k.upper() not in endpoint_overrides}


def run(cfg, operation, args, timeout=30):
    env = command_env()
    try:
        result = subprocess.run(['docker', '--context', cfg['docker_context'], *args],
                                cwd=ops.ROOT, env=env, shell=False, capture_output=True,
                                text=True, encoding='utf-8', errors='replace', timeout=timeout)
    except (subprocess.TimeoutExpired, KeyboardInterrupt):
        raise Uncertain('Docker operation interrupted or timed out; inspect target before retry') from None
    if result.returncode != 0:
        raise Uncertain('Docker operation failed; inspect target before retry')
    # Mutation output is intentionally ignored. Never return or print it.


class Uncertain(Exception):
    pass


def project_matches_environment(environment, project):
    if not isinstance(project, str):
        return False
    if environment == 'local':
        pattern = r'sixpay-keycloak-kci07-[a-z0-9][a-z0-9-]{0,39}'
    elif environment in ('staging', 'production'):
        pattern = r'sixpay-keycloak-' + environment + r'(?:-[a-z0-9][a-z0-9-]{0,39})?'
    else:
        return False
    return re.fullmatch(pattern, project) is not None


def guard(cfg):
    if cfg['environment'] != 'local':
        import iam_target
        env = cfg['environment']
        ops.require(project_matches_environment(env, cfg['compose_project']),
            'Dedicated environment-specific Compose project required')
        try:
            iam_target.profile_addresses(env, cfg['allowed_addresses'], cfg['approval_ref'])
            iam_target.distinct_on_host_origins(cfg['direct_origin'], cfg['issuer_origin'], direct_loopback=ops.direct_loopback(cfg))
        except iam_target.Blocked as exc:
            raise ops.Blocked(str(exc)) from None
        direct = urlsplit(cfg['direct_origin']).port
        issuer = urlsplit(cfg['issuer_origin']).port or 443
        ops.require(direct is not None and direct not in (443, issuer),
                    'Dedicated direct HTTPS port required')
        return
    ops.require(project_matches_environment('local', cfg['compose_project']),
                'Lifecycle requires a dedicated KCI07 project; existing labs protected')
    direct = urlsplit(cfg['direct_origin']).port
    issuer = urlsplit(cfg['issuer_origin']).port
    ops.require(issuer is not None and direct != issuer and
                not {direct, issuer}.intersection({443, 8643, 9444}),
                'Dedicated non-KCI06 LOCAL HTTPS listener ports required')


def context(cfg):
    ops.docker_context_guard(cfg)


def pg_guard(cfg, expected, running=True, keycloak_id=None):
    """Require a dedicated, independently identified database container."""
    project = cfg['compose_project']
    context(cfg)
    fmt = ('{{.Id}}\n{{.Name}}\n{{.Config.Image}}\n{{.State.Status}}\n'
           '{{json .Mounts}}\n{{json .NetworkSettings.Networks}}\n'
           '{{json .HostConfig.PortBindings}}')
    lines = ops.docker(cfg, 'inspect', '--type', 'container', '--format', fmt, expected).splitlines()
    ops.require(len(lines) == 7, 'Unexpected PostgreSQL inspection representation')
    cid, name, image, state, mounts, networks, ports = lines
    ops.require(cid == expected and name == '/' + project + '-postgres' and image == 'postgres:15',
                'PostgreSQL identity or version mismatch')
    ops.require(not running or state == 'running', 'Dedicated PostgreSQL must be running')
    mounts = json.loads(mounts)
    volume = project + '-pgdata'
    ops.require(len(mounts) == 1 and mounts[0].get('Type') == 'volume' and
                mounts[0].get('Name') == volume and mounts[0].get('Destination') ==
                '/var/lib/postgresql/data' and mounts[0].get('RW') is True, 'Unexpected PostgreSQL storage')
    ops.require(set(json.loads(networks)) == {project + '-pg-net'}, 'Unexpected PostgreSQL network')
    ops.require(not any((json.loads(ports) or {}).values()), 'PostgreSQL must not publish ports')
    if cfg['environment'] != 'local':
        info = json.loads(ops.docker(cfg, 'network', 'inspect', '--format', '{{json .}}', project + '-pg-net'))
        ops.require(info.get('Driver') == 'bridge' and info.get('Scope') == 'local' and
                    info.get('Internal') is True, 'Dedicated internal PostgreSQL bridge required')
    volume_info = ops.docker(cfg, 'volume', 'inspect', '--format', '{{json .Driver}}\n{{json .Options}}', volume).splitlines()
    ops.require(len(volume_info) == 2 and json.loads(volume_info[0]) == 'local' and
                not json.loads(volume_info[1]), 'Dedicated plain local volume required')
    users = ops.docker(cfg, 'ps', '-a', '--no-trunc', '--filter', 'volume=' + volume,
                       '--format', '{{.ID}}').splitlines()
    ops.require(users == [expected], 'PostgreSQL volume is not exclusively attached to selected database')
    peers = json.loads(ops.docker(cfg, 'network', 'inspect', '--format', '{{json .Containers}}',
                                 project + '-pg-net')) or {}
    allowed = {expected} | ({keycloak_id} if keycloak_id else set())
    ops.require(set(peers).issubset(allowed) and (not running or expected in peers),
                'Unexpected active peer on dedicated PostgreSQL network')


def parse_runtime_env(items):
    """Decode Docker Env; a bare name is an explicit unset, not an empty value."""
    ops.require(isinstance(items, list), 'Invalid runtime environment representation')
    seen = set()
    env = {}
    for item in items:
        ops.require(isinstance(item, str) and '\x00' not in item,
                    'Invalid runtime environment representation')
        name, separator, value = item.partition('=')
        ops.require(bool(name) and name not in seen, 'Invalid or duplicate runtime environment key')
        seen.add(name)
        if separator:
            env[name] = value
    return env


def target(cfg, expected, preparing=False, native=None):
    context(cfg)
    ids = ops.docker(cfg, 'ps', '-a', '--no-trunc', '--filter',
                     'label=com.docker.compose.project=' + cfg['compose_project'], '--filter',
                     'label=com.docker.compose.service=keycloak', '--format', '{{.ID}}').splitlines()
    ops.require(ids == [expected], 'Expected full container ID does not match unique target')
    fmt = ('{{.Id}}\n{{.State.Status}}\n{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}\n'
           '{{.Config.Image}}\n{{json .Config.Labels}}\n{{json .HostConfig.PortBindings}}\n'
           '{{json .Config.Cmd}}\n{{.HostConfig.NetworkMode}}\n'
           '{{.HostConfig.Privileged}}\n{{json .Mounts}}\n'
           '{{json .NetworkSettings.Networks}}\n{{json .Config.Env}}')
    lines = ops.docker(cfg, 'inspect', '--type', 'container', '--format', fmt, expected).splitlines()
    ops.require(len(lines) == 12, 'Unexpected container configuration')
    cid, state, health, image, labels, ports, cmd, network, privileged, mounts, networks, env = lines
    labels, ports, mounts = json.loads(labels), json.loads(ports), json.loads(mounts)
    # Read internally for configuration comparison only; never log environment or values.
    env = parse_runtime_env(json.loads(env))
    ops.require(cid == expected and labels.get('com.docker.compose.project') == cfg['compose_project']
                and labels.get('com.docker.compose.service') == 'keycloak', 'Container identity mismatch')
    ops.require(image == ops.keycloak_image(cfg) and json.loads(cmd) == ['start'] and network != 'host'
                and privileged == 'false', 'Unexpected runtime profile')
    if native:
        from keycloak_installation import native_runtime
        native_runtime(cfg, native, expected, env, mounts)
        runtime_guard(cfg, {**env, 'KC_DB_URL_HOST': cfg['compose_project'] + '-postgres',
                           'KC_DB_URL_PORT': '5432'}, preparing=preparing, native=True)
    else:
        runtime_guard(cfg, env, preparing=preparing)
    names = set(json.loads(networks))
    project = cfg['compose_project']
    ops.require(names == {project + '_default', project + '-pg-net', project + '-iam-net'},
                'Unexpected or shared network names')
    if cfg['environment'] != 'local':
        runtime_networks = json.loads(networks)
        aliases = runtime_networks[project + '-iam-net'].get('Aliases') or []
        if ops.direct_loopback(cfg):
            issuer_host = urlsplit(cfg['issuer_origin']).hostname
            ops.require(all(issuer_host not in (n.get('Aliases') or []) for n in runtime_networks.values()),
                        'Canonical IAM alias must not bypass Caddy')
        ops.require((ops.direct_loopback(cfg) or urlsplit(cfg['direct_origin']).hostname in aliases) and
                    urlsplit(cfg['issuer_origin']).hostname not in aliases, 'Private IAM runtime alias mismatch')
    bindings = ports.get('8443/tcp') or []
    ops.require(bool(bindings) and all(b.get('HostIp') in ('127.0.0.1', '::1') and
                b.get('HostPort') == str(urlsplit(cfg['direct_origin']).port) for b in bindings)
                and not any(v for k, v in ports.items() if k != '8443/tcp'), 'Unexpected port bindings')
    destinations = {'/opt/keycloak/conf/kci-server.crt', '/opt/keycloak/conf/kci-server.key'}
    if native:
        destinations.add('/opt/keycloak/conf/kci-pg-ca.pem')
    ops.require(len(mounts) == len(destinations) and {m.get('Destination') for m in mounts} == destinations and
                all(m.get('Type') == 'bind' and m.get('RW') is False for m in mounts), 'Unexpected mounts')
    return state, health


def remote_proxy_guard(cfg, env):
    import iam_target
    admin = ops.origin(env.get('KC_HOSTNAME_ADMIN'))
    def authority(value):
        p = urlsplit(value)
        return p.hostname, p.port or 443
    ops.require(authority(admin) not in (authority(cfg['direct_origin']), authority(cfg['issuer_origin'])),
                'Separate private administration origin required')
    ops.require(env.get('KC_PROXY_HEADERS') == 'xforwarded', 'Expected Caddy forwarded header mode')
    values = env.get('KC_PROXY_TRUSTED_ADDRESSES')
    ops.require(isinstance(values, str) and bool(values), 'Exact Caddy source addresses required')
    for item in values.split(','):
        try:
            network = ipaddress.ip_network(item.strip(), strict=True)
            address = network.network_address
            ops.require(network.num_addresses == 1 and not getattr(address, 'ipv4_mapped', None)
                        and (address.is_loopback or iam_target.private_address(address)),
                        'Only exact private or loopback Caddy source addresses supported')
        except ValueError:
            raise ops.Blocked('Invalid Caddy source address') from None


def runtime_guard(cfg, env, preparing=False, native=False):
    ops.require_native_strategy(cfg, native if native else None)
    expected = {'KC_DB': 'postgres', 'KC_HTTP_ENABLED': 'false', 'KC_HOSTNAME_STRICT': 'true',
                'KC_HOSTNAME': cfg['issuer_origin'], 'KC_DB_URL_DATABASE': ops.database(cfg),
                'KC_DB_USERNAME': ops.db_user(cfg), 'KC_DB_SCHEMA': 'public'}
    ops.require(all(env.get(k) == v for k, v in expected.items()) and
                env.get('KC_DB_URL_HOST') == cfg['compose_project'] + '-postgres' and
                str(env.get('KC_DB_URL_PORT')) == '5432' and
                not any(k in env for k in ('KEYCLOAK_ADMIN', 'KEYCLOAK_ADMIN_PASSWORD')),
                'Unexpected runtime or database configuration')
    ops.require(not any(k in env for k in ('KC_DB_URL', 'KC_DB_URL_FULL')),
                'Full JDBC URL override forbidden')
    ops.require(native or not any(k in env for k in ('KC_DB_URL_PROPERTIES', 'KC_DB_TLS_MODE', 'KC_DB_TLS_TRUST_STORE_FILE')),
                'Native TLS configuration requires explicit native strategy')
    if cfg['environment'] != 'local':
        remote_proxy_guard(cfg, env)
    bootstrap = ('KC_BOOTSTRAP_ADMIN_USERNAME', 'KC_BOOTSTRAP_ADMIN_PASSWORD')
    present = [k for k in bootstrap if k in env and (not preparing or env[k] is not None)]
    if preparing and present:
        ops.require(len(present) == 2 and all(isinstance(env[k], str) and env[k] for k in bootstrap),
                    'Fresh preparation requires both nonempty bootstrap values or neither')
    else:
        ops.require(not present, 'Bootstrap credentials must be absent for lifecycle')


def prepare(cfg, env_file, native=None):
    ops.require_native_strategy(cfg, native)
    context(cfg)
    if cfg['environment'] != 'local':
        stat = env_file.stat()
        ops.require(stat.st_uid == os.geteuid() and stat.st_mode & 0o077 == 0,
                    'Non-LOCAL dotenv must be operator-owned and mode 0600 or stricter')
    args = ['compose', '-p', cfg['compose_project'], '--env-file', str(env_file)]
    for f in FILES:
        args.extend(('-f', f))
    if native:
        args.extend(('-f', 'docker-compose.native-postgres.yml'))
    if ops.native_profile(cfg):
        args.extend(('-f', 'docker-compose.native-profile.yml'))
    # Resolved configuration contains secrets: keep in memory, never print.
    env = command_env()
    result = subprocess.run(['docker', '--context', cfg['docker_context'], *args, 'config', '--format', 'json'],
                            cwd=ops.ROOT, env=env, shell=False, capture_output=True,
                            text=True, encoding='utf-8', errors='replace', timeout=30)
    ops.require(result.returncode == 0 and len(result.stdout) <= 200000, 'Compose configuration invalid')
    model = json.loads(result.stdout)
    ops.require(model.get('name') == cfg['compose_project'], 'Compose project mismatch')
    services = model['services']
    kc = services['keycloak']
    pg = services['postgres-ready']
    e = kc['environment']
    ops.require(set(services) == {'keycloak', 'postgres-ready'} and kc['image'] == ops.keycloak_image(cfg)
                and pg['image'] == ops.pg_image(cfg) and kc['command'] == ['start'], 'Unexpected Compose model')
    pe = pg['environment']
    ops.require(pe['PGHOST'] == e['KC_DB_URL_HOST'] and str(pe['PGPORT']) == str(e['KC_DB_URL_PORT'])
                and pe['PGDATABASE'] == e['KC_DB_URL_DATABASE'] and pe['PGUSER'] == e['KC_DB_USERNAME']
                and isinstance(e['KC_DB_PASSWORD'], str) and bool(e['KC_DB_PASSWORD'])
                and pe['PGPASSWORD'] == e['KC_DB_PASSWORD'], 'Inconsistent PostgreSQL probe configuration')
    if native:
        from keycloak_installation import native_model
        native_model(cfg, native, kc, pg)
        # Reuse all common runtime constraints, not the Docker DB hostname rule.
        runtime_guard(cfg, {**e, 'KC_DB_URL_HOST': cfg['compose_project'] + '-postgres',
                           'KC_DB_URL_PORT': '5432'}, preparing=True, native=True)
    else:
        runtime_guard(cfg, e, preparing=True)
    if cfg['environment'] != 'local':
        host = urlsplit(cfg['direct_origin']).hostname
        ops.require(not re.fullmatch(r'[0-9.]+', host) and ':' not in host and
                    (kc['networks']['private-iam'].get('aliases') == ['keycloak'] if ops.direct_loopback(cfg)
                     else kc['networks']['private-iam'].get('aliases') == [host]),
                    'Set private IAM alias to the direct DNS hostname')
    ports = kc['ports']
    ops.require(len(ports) == 1 and ports[0].get('host_ip') == '127.0.0.1'
                and str(ports[0]['target']) == '8443' and str(ports[0]['published']) ==
                str(urlsplit(cfg['direct_origin']).port), 'Unexpected Compose publication')
    for name, suffix in (('shared-postgres', '-pg-net'), ('private-iam', '-iam-net')):
        net = model['networks'][name]
        ops.require(net.get('external') is True and net['name'] == cfg['compose_project'] + suffix,
                    'Dedicated external networks required')
        ops.docker(cfg, 'network', 'inspect', '--format', '{{.Id}}', net['name'])
    certs = {}
    for mount in kc['volumes']:
        ops.require(mount.get('read_only') is True and mount.get('type') == 'bind', 'Unexpected certificate mount')
        certs[mount['target']] = ops.external_file(mount['source'])
    expected_certs = {'/opt/keycloak/conf/kci-server.crt', '/opt/keycloak/conf/kci-server.key'}
    if native:
        expected_certs.add('/opt/keycloak/conf/kci-pg-ca.pem')
    ops.require(len(kc['volumes']) == len(expected_certs) and set(certs) == expected_certs,
                'Unexpected certificate mount targets')
    ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER).load_cert_chain(
        str(certs['/opt/keycloak/conf/kci-server.crt']), str(certs['/opt/keycloak/conf/kci-server.key']),
        password=lambda: '')
    ops.http_reader(cfg, cfg['direct_origin'])
    ops.http_reader(cfg, cfg['issuer_origin'])
    for image in (ops.keycloak_image(cfg), ops.pg_image(cfg)):
        if ops.native_profile(cfg):
            ident = ops.docker(cfg, 'image', 'inspect', '--format', '{{.Id}}', image)
            ops.require(re.fullmatch(r'sha256:[0-9a-f]{64}', ident), 'Preload the approved image on the deployment host')
            continue
        # Never refresh a tag already present; other labs may depend on it.
        images = ops.docker(cfg, 'image', 'ls', '--filter', 'reference=' + image, '--format', '{{.ID}}')
        if not images:
            ops.require(cfg['environment'] == 'local', 'Preload the approved image on the deployment host')
            run(cfg, 'install', ['pull', image], timeout=600)
    return args, model


def install(cfg, env_file):
    prepare(cfg, env_file)
    print('PREPARED: Compose and local prerequisites checked, images available; no container created')
    print('NOT_RUN: actual database readiness, service installation, TLS runtime and identity continuity')


def wait(cfg, expected, stopped=False, native=None):
    deadline = time.monotonic() + 420
    while True:
        state, health = target(cfg, expected, native=native) if native else target(cfg, expected)
        if stopped and state == 'exited':
            return
        if not stopped and state == 'running' and health == 'healthy':
            return
        if time.monotonic() >= deadline or state in ('dead', 'removing') or (not stopped and state == 'exited'):
            raise Uncertain('Desired state not reached; inspect target before retry')
        time.sleep(5)


def execute(cfg, args):
    if cfg['environment'] != 'local':
        from keycloak_installation import execute as industrial_execute
        return industrial_execute(cfg, args)
    guard(cfg)
    ops.require(isinstance(args.postgres_container_id, str) and
                re.fullmatch(r'[a-f0-9]{64}', args.postgres_container_id), 'Full dedicated PostgreSQL container ID required')
    if args.operation == 'install':
        ops.require(args.env_file and not args.container_id, 'Install requires external env file only')
        env_file = ops.external_file(args.env_file)
    else:
        ops.require(not args.env_file and isinstance(args.container_id, str) and
                    re.fullmatch(r'[a-f0-9]{64}', args.container_id), 'Full container ID required')
    if args.dry_run:
        print('PLAN_ONLY: offline target and input validation; no Docker or network request')
        return 0
    ops.require(args.confirm == cfg['compose_project'], 'Explicit project confirmation required')
    pg_guard(cfg, args.postgres_container_id, running=args.operation != 'stop',
             keycloak_id=args.container_id)
    if args.operation == 'install':
        install(cfg, env_file)
        return 0
    return change_state(cfg, args)


def change_state(cfg, args, native=None):
    expected = args.container_id
    def inspect():
        return target(cfg, expected, native=native) if native else target(cfg, expected)
    state, health = inspect()
    if args.operation != 'stop':
        ops.http_reader(cfg, cfg['direct_origin'])
        ops.http_reader(cfg, cfg['issuer_origin'])
    op = args.operation
    ops.require(state in ('running', 'exited'), 'Only previously started containers are supported')
    if op == 'restart':
        ops.require(state == 'running' and health == 'healthy', 'Restart requires a healthy running target')
    changed = False
    try:
        if op == 'stop':
            if state == 'running':
                changed = True
                run(cfg, op, ['stop', '--time', '60', expected], timeout=90)
                if native:
                    wait(cfg, expected, stopped=True, native=native)
                else:
                    wait(cfg, expected, stopped=True)
            print('STOPPED: selected container only; no removal' if changed else 'ALREADY_STOPPED: no action')
            return 0
        if op == 'start' and state != 'running':
            changed = True
            run(cfg, op, ['start', expected], timeout=90)
        elif op == 'restart':
            changed = True
            run(cfg, op, ['restart', '--time', '60', expected], timeout=120)
        if native:
            wait(cfg, expected, native=native)
        else:
            wait(cfg, expected)
        if cfg['environment'] == 'local':
            ops.verify_docker(cfg)
        else:
            ops.verify_docker(cfg, expected)
        ops.verify_http(cfg)
        ops.check(inspect() == ('running', 'healthy'), 'Target changed after verification')
    except (Exception, KeyboardInterrupt):
        if changed:
            raise Uncertain('Mutation attempted; final verification incomplete; inspect target before retry') from None
        raise
    if cfg['environment'] == 'local' and not native:
        print('NOT_RUN: fresh database readiness probe, administrator/credential continuity, backup and remote isolation')
    else:
        print('NOT_RUN: administrator/credential continuity, backup and remote isolation')
    print('VERIFIED: lifecycle and initial read-only verification scope; identity continuity not tested')
    return 0
