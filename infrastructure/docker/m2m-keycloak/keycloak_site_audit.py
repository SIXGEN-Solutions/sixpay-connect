"""Read-only site inventory before adapting an independently prepared deployment.

No Docker create/run/exec, service changes, SQL, credential display, or admission.
The report contains only selected configuration and runtime facts.
"""
import argparse
import ipaddress
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
from urllib.parse import parse_qs, urlsplit


NAME = re.compile(r'[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}')
ID = re.compile(r'[a-f0-9]{64}')
IMAGE = re.compile(r'[a-zA-Z0-9][a-zA-Z0-9_./:@-]{0,199}')
FILE = re.compile(r'/[a-zA-Z0-9_./-]{1,399}')
EXPECTED = {
    'image': 'quay.io/keycloak/keycloak:26.8.2-3',
    'hostname': 'https://iam-sandbox.laregionalebank.com',
    'db_host': 'pg-sixpay-sandbox.laregionalesa.lan',
    'db_port': '5432',
    'db_name': 'sixpay_keycloakdb',
    'db_role': 'keycloak_app',
}


class Blocked(Exception):
    pass


def safe(value, pattern=NAME):
    return value if isinstance(value, str) and pattern.fullmatch(value) else None


def require(ok, message):
    if not ok:
        raise Blocked(message)


def command_env():
    return {k:v for k,v in os.environ.items() if not k.upper().startswith(
        ('DOCKER_', 'COMPOSE_', 'KEYCLOAK_', 'KC_', 'PG'))}


def call(args, cwd=None):
    result = subprocess.run(args, env=command_env(), shell=False, capture_output=True,
                            timeout=30, check=False, cwd=cwd)
    require(result.returncode == 0 and len(result.stdout) <= 2_000_000,
            'Read-only command failed or output too large')
    return result.stdout.decode('utf-8').strip()


def docker(context, *args, cwd=None):
    return call(['docker', '--context', context, *args], cwd=cwd)


def environment(value):
    if isinstance(value, dict):
        return value
    if isinstance(value, list):
        out = {}
        for item in value:
            if isinstance(item, str):
                key, sep, val = item.partition('=')
                if key in out:
                    raise Blocked('Duplicate environment key')
                out[key] = val if sep else None
        return out
    return {}


def jdbc(env):
    url = env.get('KC_DB_URL')
    result = {'mode': 'url' if url else 'components',
              'host': None, 'port': None, 'database': None, 'sslmode': None,
              'sslrootcert': None, 'url_credentials_or_unrecognized_options': False}
    try:
        if url:
            if not isinstance(url, str) or not url.startswith('jdbc:postgresql://'):
                raise ValueError()
            p = urlsplit(url[5:])
            query = parse_qs(p.query, keep_blank_values=True, strict_parsing=True)
            result.update(host=safe(p.hostname), port=str(p.port or 5432),
                          database=safe(p.path.removeprefix('/')))
            if p.username or p.password or p.fragment or set(query) - {'sslmode','sslrootcert','currentSchema'}:
                result['url_credentials_or_unrecognized_options'] = True
        else:
            result.update(host=safe(env.get('KC_DB_URL_HOST')), port=safe(str(env.get('KC_DB_URL_PORT','5432'))),
                          database=safe(env.get('KC_DB_URL_DATABASE')))
            props = env.get('KC_DB_URL_PROPERTIES') or ''
            query = parse_qs(props.lstrip('?'), keep_blank_values=True, strict_parsing=True)
            if set(query) - {'sslmode','sslrootcert','currentSchema'}:
                result['url_credentials_or_unrecognized_options'] = True
        modes = query.get('sslmode',[])
        if len(modes) == 1 and modes[0] in ('disable','allow','prefer','require','verify-ca','verify-full'):
            result['sslmode'] = modes[0]
        roots = query.get('sslrootcert',[])
        if len(roots) == 1:
            result['sslrootcert'] = safe(roots[0], FILE)
    except (ValueError, TypeError, AttributeError):
        result['url_credentials_or_unrecognized_options'] = True
    result['role'] = safe(env.get('KC_DB_USERNAME'))
    result['password_present'] = bool(env.get('KC_DB_PASSWORD'))
    return result


def origin(value):
    try:
        p = urlsplit(value)
        if p.scheme != 'https' or p.username or p.password or p.path not in ('','/') or p.query or p.fragment:
            return None
        if not safe(p.hostname):
            return None
        return 'https://' + p.hostname + (':' + str(p.port) if p.port else '')
    except (ValueError, TypeError, AttributeError):
        return None


def proxy_addresses(value):
    if not isinstance(value,str):
        return []
    try:
        return [str(ipaddress.ip_network(x.strip(), strict=False)) for x in value.split(',')]
    except ValueError:
        return []


def facts(env):
    env = environment(env)
    result = {
        'db': jdbc(env),
        'postgres_mode': env.get('KC_DB') == 'postgres',
        'issuer': origin(env.get('KC_HOSTNAME')),
        'admin_origin': origin(env.get('KC_HOSTNAME_ADMIN')),
        'hostname_strict': str(env.get('KC_HOSTNAME_STRICT')).lower() == 'true',
        'http_disabled': str(env.get('KC_HTTP_ENABLED')).lower() == 'false',
        'proxy_headers_xforwarded': env.get('KC_PROXY_HEADERS') == 'xforwarded',
        'trusted_proxy_addresses': proxy_addresses(env.get('KC_PROXY_TRUSTED_ADDRESSES')),
        'server_cert_path': safe(env.get('KC_HTTPS_CERTIFICATE_FILE'), FILE),
        'server_key_path': safe(env.get('KC_HTTPS_CERTIFICATE_KEY_FILE'), FILE),
        'bootstrap_username_set': bool(env.get('KC_BOOTSTRAP_ADMIN_USERNAME')),
        'bootstrap_password_set': bool(env.get('KC_BOOTSTRAP_ADMIN_PASSWORD')),
        'bootstrap_keys_present': any(k in env for k in ('KC_BOOTSTRAP_ADMIN_USERNAME','KC_BOOTSTRAP_ADMIN_PASSWORD')),
        'legacy_admin_keys_present': any(k in env for k in ('KEYCLOAK_ADMIN','KEYCLOAK_ADMIN_PASSWORD')),
    }
    return result


def model_ports(items):
    return [{'host_ip': safe(x.get('host_ip'), re.compile(r'[0-9a-fA-F:.]{1,45}')),
             'target': int(x['target']) if str(x.get('target','')).isdigit() else None,
             'published': int(x['published']) if str(x.get('published','')).isdigit() else None,
             'protocol': x.get('protocol','tcp') if x.get('protocol','tcp') in ('tcp','udp','sctp') else None}
            for x in items if isinstance(x,dict)] if isinstance(items,list) else []


def runtime_ports(value):
    rows=[]
    for key, bindings in (value or {}).items():
        target,_,protocol=key.partition('/')
        for b in bindings or []:
            rows.append({'host_ip': b.get('HostIp'), 'target':target,
                        'published':b.get('HostPort'), 'protocol':protocol})
    return model_ports(rows)


def loopback_only(ports):
    return ports == [{'host_ip':'127.0.0.1','target':8443,'published':8643,'protocol':'tcp'}]


def mounts(items, runtime=False):
    result=[]
    for item in items or []:
        if not isinstance(item,dict):
            continue
        kind = item.get('Type' if runtime else 'type')
        source = item.get('Source' if runtime else 'source')
        destination = item.get('Destination' if runtime else 'target')
        result.append({'type':kind if kind in ('bind','volume','tmpfs') else None,
                       'source':safe(source,FILE) if kind=='bind' else safe(source),
                       'target':safe(destination,FILE),
                       'read_only': item.get('RW') is False if runtime else item.get('read_only') is True})
    return result


def model_summary(model):
    project=safe(model.get('name'))
    require(project, 'Compose project name could not be determined')
    services=model.get('services',{})
    require(isinstance(services,dict) and isinstance(services.get('keycloak'),dict),
            'No exact keycloak service in resolved model')
    kc=services['keycloak']
    all_ports=kc.get('ports',[])
    ports=model_ports(all_ports)
    networks=kc.get('networks',{})
    keys=networks if isinstance(networks,(dict,list)) else []
    definitions=model.get('networks',{})
    network_facts=[]
    for key in keys:
        item=definitions.get(key,{})
        options=networks.get(key,{}) if isinstance(networks,dict) else {}
        network_facts.append({'name':safe(item.get('name',key)), 'external':item.get('external') is True,
          'canonical_issuer_alias':EXPECTED['hostname'].split('://')[1] in ((options or {}).get('aliases') or [])})
    return {'project':project,'image':safe(kc.get('image'),IMAGE),'production_start':kc.get('command')==['start'],
            'loopback_https_only':isinstance(all_ports,list) and len(ports)==len(all_ports) and loopback_only(ports),
            'ports':ports,'networks':network_facts,'mounts':mounts(kc.get('volumes',[])),
            'healthcheck_present':bool(kc.get('healthcheck')),'iam':facts(kc.get('environment',{})),
            'service_count':len(services),'postgres_probe_present':'postgres-ready' in services}


def runtime_summary(raw, compose_file, project):
    config=raw.get('Config',{})
    labels=config.get('Labels') or {}
    paths=labels.get('com.docker.compose.project.config_files','').split(',')
    matched=str(compose_file) in paths
    state=raw.get('State',{})
    health=state.get('Health') or {}
    host=raw.get('HostConfig',{})
    ports=runtime_ports(host.get('PortBindings'))
    nets=raw.get('NetworkSettings',{}).get('Networks') or {}
    return {'id':safe(raw.get('Id'),ID),'project':safe(labels.get('com.docker.compose.project')),
            'compose_file_matches':matched,'project_matches':labels.get('com.docker.compose.project')==project,
            'image':safe(config.get('Image'),IMAGE),'image_id':safe(raw.get('Image'),re.compile(r'sha256:[a-f0-9]{64}')),
            'state':state.get('Status') if state.get('Status') in ('created','running','paused','restarting','removing','exited','dead') else None,
            'health':health.get('Status') if health.get('Status') in ('healthy','unhealthy','starting') else None,
            'production_start':config.get('Cmd')==['start'],'privileged':host.get('Privileged') is True,
            'loopback_https_only':loopback_only(ports),'ports':ports,'mounts':mounts(raw.get('Mounts',[]),True),
            'networks':[{'name':safe(name),'canonical_issuer_alias':EXPECTED['hostname'].split('://')[1] in (item.get('Aliases') or [])}
                        for name,item in nets.items()],
            'iam':facts(config.get('Env',[]))}


def check_target(obj):
    iam=obj['iam'];db=iam['db']
    return {'image_matches_documented':obj['image']==EXPECTED['image'],
            'issuer_matches_documented':iam['issuer']==EXPECTED['hostname'],
            'database_identity_matches':iam['postgres_mode'] and all(db[k]==EXPECTED[v] for k,v in
               [('host','db_host'),('port','db_port'),('database','db_name'),('role','db_role')]),
            'postgres_verify_full_configured':db['sslmode']=='verify-full' and db['sslrootcert'] is not None
                and not db['url_credentials_or_unrecognized_options'],
            'loopback_https_only':obj['loopback_https_only'],
            'private_admin_origin_matches':iam['admin_origin']==EXPECTED['hostname']+':9444',
            'proxy_restricted':iam['proxy_headers_xforwarded'] and bool(iam['trusted_proxy_addresses'])
                and all(ipaddress.ip_network(x).num_addresses==1 for x in iam['trusted_proxy_addresses']),
            'canonical_alias_absent':not any(n['canonical_issuer_alias'] for n in obj['networks'])}


def protected_file(value, private=False):
    path=Path(value)
    require(path.is_absolute() and not path.is_symlink() and path.is_file(),'Absolute regular file required')
    st=path.stat()
    if private and os.name!='nt':
        require(st.st_uid==os.geteuid() and stat.S_IMODE(st.st_mode)&0o077==0,
                'Dotenv must be operator-owned with no group/other access')
    return path.resolve(strict=True)


def collect(args):
    compose=protected_file(args.compose_file)
    env=protected_file(args.env_file,True) if args.env_file else None
    require(safe(args.context),'Exact Docker context required')
    require(not args.project or safe(args.project),'Invalid Compose project name')
    if args.dry_run:
        return 0, {'status':'PLAN_ONLY','docker_invoked':False}
    require(sys.platform.startswith('linux'),'Run live inventory on the Linux deployment host')
    endpoint=json.loads(docker(args.context,'context','inspect',args.context,'--format','{{json .Endpoints.docker}}'))
    require(endpoint.get('Host')=='unix:///var/run/docker.sock','Approved local Docker socket required')
    report={'status':'AUDIT_COMPLETE','model':None,'runtime':[],'network_inventory':[],
            'unrelated_keycloak_containers':0,'live_tls_sql_iam':'NOT_RUN','admission':'NOT_GRANTED'}
    cmd=['compose']
    if args.project: cmd += ['-p',args.project]
    if env: cmd += ['--env-file',str(env)]
    cmd += ['-f',str(compose),'config','--format','json']
    try:
        report['model']=model_summary(json.loads(docker(args.context,*cmd,cwd=compose.parent)))
        report['model']['checks']=check_target(report['model'])
    except (Blocked,ValueError,TypeError,KeyError):
        report['status']='AUDIT_INCOMPLETE'
        report['model_error']='Compose model not available; check exact file, project and interpolation inputs locally'
    project=report['model']['project'] if report['model'] else args.project
    ids=docker(args.context,'ps','-a','--no-trunc','--filter','label=com.docker.compose.service=keycloak','--format','{{.ID}}').splitlines()
    require(len(ids)<=100 and all(ID.fullmatch(i) for i in ids),'Unexpected container list')
    for cid in ids:
        raw=json.loads(docker(args.context,'inspect','--type','container','--format','{{json .}}',cid))
        require(raw.get('Id')==cid,'Container identity changed during audit')
        summary=runtime_summary(raw,compose,project)
        if summary['compose_file_matches'] or (project and summary['project_matches']):
            summary['checks']=check_target(summary)
            report['runtime'].append(summary)
        else:
            report['unrelated_keycloak_containers']+=1
    names=set()
    for item in ([report['model']] if report['model'] else [])+report['runtime']:
        names.update(n['name'] for n in item['networks'] if n['name'])
    for name in sorted(names):
        try:
            raw=json.loads(docker(args.context,'network','inspect','--format','{{json .}}',name))
            require(raw.get('Name')==name,'Network identity mismatch')
            subnets=[]
            for n in raw.get('IPAM',{}).get('Config') or []:
                try: subnets.append(str(ipaddress.ip_network(n['Subnet'],strict=False)))
                except (ValueError,KeyError,TypeError): pass
            report['network_inventory'].append({'name':name,'driver':safe(raw.get('Driver')),
                'internal':raw.get('Internal') is True,'subnets':subnets,'active_peer_count':len(raw.get('Containers') or {})})
        except (Blocked,ValueError,TypeError,KeyError):
            report['network_inventory'].append({'name':name,'status':'UNAVAILABLE'})
    report['identity_status']=('NO_MATCHING_CONTAINER' if not report['runtime'] else
        'MATCHING_CONTAINER' if len(report['runtime'])==1 and report['runtime'][0]['compose_file_matches'] and
        report['runtime'][0]['project_matches'] else 'REVIEW_REQUIRED')
    return (0 if report['status']=='AUDIT_COMPLETE' else 2),report


def main(argv=None):
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--compose-file',required=True)
    p.add_argument('--env-file')
    p.add_argument('--project',help='Exact independently observed Compose project, only if explicitly used at deployment')
    p.add_argument('--context',default='default')
    p.add_argument('--dry-run',action='store_true')
    try:
        code,result=collect(p.parse_args(argv))
        print(json.dumps(result,indent=2,sort_keys=True))
        return code
    except (Exception,KeyboardInterrupt):
        print('BLOCKED: site inventory could not complete; no mutation attempted',file=sys.stderr)
        return 2


if __name__=='__main__':
    sys.exit(main())
