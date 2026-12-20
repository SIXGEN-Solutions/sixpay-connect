"""Explicit IAM target policy. No implicit proxies, redirects or DNS rebinding."""
import http.client
import ipaddress
import re
import socket
import ssl
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import urlsplit
from urllib.request import (build_opener, ProxyHandler, HTTPRedirectHandler,
                            HTTPHandler, HTTPSHandler)
from uuid import UUID


class Blocked(Exception):
    """An invalid or unauthorized target; never include credentials."""


LEGACY_HOSTS = {'localhost', '127.0.0.1', '::1'}
PRIVATE_NETWORKS = tuple(ipaddress.ip_network(n) for n in (
    '10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16', 'fc00::/7'))


def require(condition, message):
    if not condition:
        raise Blocked(message)


def parsed_origin(value, *, explicit_port=True):
    require(isinstance(value, str) and value and not any(
        c.isspace() or ord(c) < 33 or ord(c) == 127 or c in '\\?#@' for c in value),
        'Invalid origin')
    try:
        p = urlsplit(value)
        port = p.port
        host = p.hostname
    except ValueError:
        raise Blocked('Invalid origin') from None
    require(p.scheme in ('http', 'https') and host and not p.username and
            not p.password and not p.query and not p.fragment and p.path in ('', '/')
            and (port is not None or not explicit_port) and (port is None or port > 0),
            'Explicit HTTP(S) origin required')
    try:
        ipaddress.ip_address(host)
        require('%' not in host, 'Scoped address forbidden')
    except ValueError:
        require(len(host) <= 253 and all(re.fullmatch(r'[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?', label)
                for label in host.split('.')), 'Invalid DNS hostname')
    display = '[' + host + ']' if ':' in host else host
    canonical = p.scheme + '://' + display + (':' + str(port) if port is not None else '')
    require(value.rstrip('/') == canonical and p.path in ('', '/'), 'Use canonical origin spelling')
    return canonical, host, port or (443 if p.scheme == 'https' else 80)


def private_address(address):
    return any(address.version == n.version and address in n for n in PRIVATE_NETWORKS)


def numeric_address(value):
    try:
        result = ipaddress.ip_address(value)
        require('%' not in value and not getattr(result, 'ipv4_mapped', None), 'Scoped/mapped addresses forbidden')
        return result
    except ValueError:
        raise Blocked('Exact IP address required (no CIDR)') from None


def profile_addresses(environment, values, approval_ref):
    """Common offline environment admission; does not authorize operations."""
    require(environment in ('local', 'staging', 'production'), 'Explicit environment required')
    require(isinstance(values, (list, tuple)) and all(isinstance(x, str) for x in values),
            'Invalid address list')
    addresses = frozenset(numeric_address(x) for x in values)
    if environment == 'local':
        require(not addresses and not approval_ref, 'Remote approval/address options not applicable to local mode')
    else:
        require(addresses and all(private_address(a) for a in addresses),
                'Remote mode requires exact approved RFC1918/ULA addresses')
        require(isinstance(approval_ref, str) and re.fullmatch(r'[A-Za-z0-9_.:/-]{1,120}', approval_ref),
                'Recorded external approval reference required')
    return addresses


def distinct_on_host_origins(base, issuer, *, direct_loopback=False):
    """Direct loopback and private canonical ingress cannot share a DNS name."""
    _, direct_host, direct_port = parsed_origin(base)
    _, issuer_host, issuer_port = parsed_origin(issuer, explicit_port=False)
    if direct_loopback:
        require(direct_host == issuer_host and direct_port not in (443, issuer_port),
                "Explicit same-name loopback requires separate direct HTTPS port")
    require(direct_loopback or direct_host != issuer_host, 'On-host direct and canonical ingress require distinct hostnames')
    try:
        direct_ip = ipaddress.ip_address(direct_host)
    except ValueError:
        direct_ip = None
    require(direct_ip is None or direct_ip.is_loopback, 'Direct endpoint must be loopback')


def explicit_https_port(value):
    canonical, _, port = parsed_origin(value, explicit_port=False)
    require(canonical.startswith('https://'), 'HTTPS required')
    return canonical if urlsplit(canonical).port is not None else canonical + ':' + str(port)


@dataclass(frozen=True)
class Policy:
    environment: str
    base: str
    issuer: str
    ca_file: str
    addresses: frozenset
    master_id: str = ''
    on_host_direct: bool = False
    direct_loopback: bool = False

    def resolve(self):
        _, host, port = parsed_origin(self.base)
        if self.direct_loopback:
            require(self.on_host_direct and self.environment in ("staging", "production"),
                    "Explicit non-LOCAL on-host policy required")
            # Keep the URL, HTTP authority and TLS SNI unchanged; only the TCP address is pinned.
            return [(socket.AF_INET, socket.SOCK_STREAM, socket.IPPROTO_TCP, ("127.0.0.1", port))]
        try:
            entries = socket.getaddrinfo(host, port, socket.AF_UNSPEC, socket.SOCK_STREAM,
                                         socket.IPPROTO_TCP)
        except OSError:
            raise Blocked('Target DNS resolution failed') from None
        require(bool(entries), 'Target DNS returned no addresses')
        result = []
        for family, socktype, proto, _, sockaddr in entries:
            require(family in (socket.AF_INET, socket.AF_INET6) and socktype == socket.SOCK_STREAM
                    and (family != socket.AF_INET6 or sockaddr[3] == 0)
                    and sockaddr[1] == port and proto == socket.IPPROTO_TCP, 'Unexpected DNS address')
            addr = numeric_address(sockaddr[0])
            require((addr.version == 4) == (family == socket.AF_INET), 'DNS family mismatch')
            if self.on_host_direct or self.environment in ('legacy', 'local'):
                require(addr.is_loopback, 'Local target resolved outside loopback')
            else:
                require(private_address(addr) and addr in self.addresses,
                        'Remote target resolved outside approved private addresses')
            numeric = (str(addr), port) if family == socket.AF_INET else (str(addr), port, 0, 0)
            endpoint = (family, socktype, proto, numeric)
            if endpoint not in result:
                result.append(endpoint)
        return result

    def connect(self, address, timeout=socket._GLOBAL_DEFAULT_TIMEOUT, source_address=None):
        _, host, port = parsed_origin(self.base)
        require(address == (host, port), 'Connection origin mismatch')
        require(source_address is None, 'Unexpected source bind')
        # Resolve once per connection and connect to validated numeric sockaddr.
        # TCP fallback occurs only before any HTTP request or TLS credential is sent.
        last = None
        for family, socktype, proto, sockaddr in self.resolve():
            sock = socket.socket(family, socktype, proto)
            try:
                if timeout is not socket._GLOBAL_DEFAULT_TIMEOUT:
                    sock.settimeout(timeout)
                sock.connect(sockaddr)
                return sock
            except OSError as exc:
                last = exc
                sock.close()
            except BaseException:
                sock.close()
                raise
        raise last or OSError('No approved endpoint reachable')


# CLI entry points are single-target, single-process. Never set from ambient env.
_active = None


def explicit():
    return _active is not None


def origin(value):
    base, host, _ = parsed_origin(value)
    if _active is None:
        require(host in LEGACY_HOSTS, 'Explicit loopback origin with port required')
    else:
        require(base == _active.base, 'Target differs from selected origin')
    return base


def issuer_for(base, realm):
    # Legacy callers keep the exact original issuer expectation.
    if _active is not None:
        require(base == _active.base, 'Issuer target origin mismatch')
        base = _active.issuer
    return base + '/realms/' + realm


def expected_master_id():
    return _active.master_id if _active is not None else ''


def add_arguments(parser, *, verifier=False):
    parser.add_argument('--environment', choices=('local', 'staging', 'production'),
                        help='Explicit target profile; omission preserves legacy loopback-only behavior')
    parser.add_argument('--issuer-origin', help='Expected canonical HTTPS origin (without /realms/...)')
    parser.add_argument('--allowed-address', action='append', default=[],
                        help='Exact approved private IP; repeat for each remote DNS address')
    parser.add_argument('--approval-ref', help='Recorded external IAM approval/change reference for remote use')
    parser.add_argument('--on-host-direct', action='store_true',
                        help='Explicit non-LOCAL direct loopback transport; retain remote policy')
    parser.add_argument("--direct-loopback", action="store_true",
                        help="Explicit same-FQDN direct TCP pin to 127.0.0.1; TLS hostname unchanged")
    if not verifier:
        parser.add_argument('--target-master-id', help='Independently confirmed master realm UUID for remote use')
        parser.add_argument('--dry-run-confirmed', action='store_true',
                            help='Operator attests prior successful dry-run on this exact target')


def configure(args, mode, *, verifier=False, on_host_direct=False):
    global _active
    _active = None
    on_host_direct = on_host_direct or getattr(args, 'on_host_direct', False)
    direct_loopback = getattr(args, "direct_loopback", False)
    require(not direct_loopback or on_host_direct, "Explicit on-host direct mode required")
    env = args.environment
    master = getattr(args, 'target_master_id', None)
    confirmed = getattr(args, 'dry_run_confirmed', False)
    if env is None:
        require(not any((args.issuer_origin, args.allowed_address, args.approval_ref, master, confirmed, on_host_direct)),
                'Explicit environment required for target policy options')
        return
    master = master or getattr(args, 'master_id', None)
    base, _, _ = parsed_origin(args.base_url)
    require(base.startswith('https://') and args.issuer_origin and args.ca_file and
            Path(args.ca_file).is_file(), 'Explicit profile requires HTTPS, issuer origin and CA file')
    issuer, _, _ = parsed_origin(args.issuer_origin, explicit_port=False)
    require(issuer.startswith('https://'), 'Expected issuer must use HTTPS')
    addresses = profile_addresses(env, args.allowed_address, args.approval_ref)
    require(mode in ('dry-run', 'apply', 'verify'), 'Invalid execution mode')
    require(not on_host_direct or env in ('staging', 'production'),
            'On-host direct mode is only for explicit non-LOCAL environments')
    if env == 'local':
        require(not confirmed, 'Remote approval/address options not applicable to local mode')
    else:
        if not verifier:
            require(master, 'Independently confirmed master UUID required')
        if mode == 'apply':
            require(confirmed, 'Prior successful dry-run attestation required')
        else:
            require(not confirmed, 'Dry-run attestation is only for Apply')
        require(not getattr(args, 'technical', False), 'Historical fixture mode is local only')
    if master:
        try:
            require(str(UUID(master)) == master, 'Canonical master UUID required')
        except ValueError:
            raise Blocked('Canonical master UUID required') from None
        existing_master = getattr(args, 'master_id', None)
        require(not existing_master or existing_master == master, 'Master UUID arguments disagree')
    if on_host_direct:
        distinct_on_host_origins(base, issuer, direct_loopback=direct_loopback)
        # The direct transport is loopback, but the deployment environment and
        # all non-LOCAL approval/identity requirements remain unchanged.
        Policy(env, explicit_https_port(issuer), issuer, args.ca_file, addresses).resolve()
    policy = Policy(env, base, issuer, args.ca_file, addresses, master or '', on_host_direct, direct_loopback)
    policy.resolve()  # Preflight before secrets; repeat validation at each actual connection.
    if env != 'local' and verifier:
        require(args.realm == 'sixpay-m2m' and args.client_id == 'sixpay-m2m-admin',
                'Remote verifier requires the approved dedicated realm and client')
    if mode == 'apply':
        import sys
        require(sys.stdin.isatty(), 'Interactive terminal required')
        phrase = 'AUTHORIZE ' + env.upper() + ' ' + base
        if env != 'local':
            phrase += ' ' + master + ' ' + args.approval_ref
        require(input('Confirm approved target, prior backup and exclusive window; type ' + phrase + ': ') == phrase,
                'Environment confirmation failed')
    _active = policy


def selected_policy(base, ca):
    base = origin(base)
    if _active is None:
        return Policy('legacy', base, base, ca, frozenset())
    require(ca == _active.ca_file, 'CA differs from selected target policy')
    return _active


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


def make_opener(base, ca=None):
    policy = selected_policy(base, ca)
    context = ssl.create_default_context(cafile=ca)
    require(context.check_hostname and context.verify_mode == ssl.CERT_REQUIRED,
            'TLS verification must remain enabled')

    def connection_factory(cls, host, **kwargs):
        conn = cls(host, **kwargs)
        conn._create_connection = policy.connect
        return conn

    def check_request(req):
        p = urlsplit(req.full_url)
        # Validate the origin without the request path/query; credentials never go
        # to a different authority even if an upstream supplies a malicious URL.
        require(not p.fragment and parsed_origin(p.scheme + '://' + p.netloc)[0] == policy.base,
                'Unexpected request origin')

    class PinnedHTTP(HTTPHandler):
        def http_open(self, req):
            check_request(req)
            require(policy.environment == 'legacy' and policy.base.startswith('http://'),
                    'Cleartext transport forbidden')
            return self.do_open(lambda host, **kw: connection_factory(http.client.HTTPConnection, host, **kw), req)

    class PinnedHTTPS(HTTPSHandler):
        def https_open(self, req):
            check_request(req)
            require(policy.base.startswith('https://'), 'HTTPS origin mismatch')
            return self.do_open(lambda host, **kw: connection_factory(http.client.HTTPSConnection, host, **kw),
                                req, context=context)

    return build_opener(ProxyHandler({}), NoRedirect(), PinnedHTTP(), PinnedHTTPS(context=context))
