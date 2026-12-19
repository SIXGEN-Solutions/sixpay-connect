"""KCI-03: explicit IAM operator bootstrap for approved targets (Keycloak 26.8.1)."""
import argparse
import getpass
import json
import re
import sys
from urllib.error import HTTPError
from urllib.parse import urlencode, quote
from urllib.request import Request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import verify_admin_hardening as hardening
import iam_target

def legacy_realm():
    # Backward compatibility: derive the name from the historical fixture.
    fixture = Path(__file__).resolve().parents[1] / 'realm' / 'sixpay-m2m-local-realm.json'
    return json.loads(fixture.read_text(encoding='utf-8'))['realm']
CLIENT = 'sixpay-m2m-admin'
ROLES = {'manage-clients', 'query-clients', 'view-clients'}
FLAGS = dict.fromkeys(('standard.token.exchange.enabled', 'oauth2.jwt.authorization.grant.enabled', 'oauth2.device.authorization.grant.enabled', 'oidc.ciba.grant.enabled'), 'false')

Blocked = iam_target.Blocked

def require(ok, message):
    if not ok:
        raise Blocked(message)

def origin(value):
    return iam_target.origin(value)


class API:
    def __init__(self, base, ca=None, readonly=False):
        self.base = origin(base)
        self.readonly = readonly
        self.token = None
        self.opener = iam_target.make_opener(self.base, ca)
        self._target_checked = False

    def call(self, path, method='GET', body=None, form=None, token=None, expected=(200,), raw_status=False):
        require(path.startswith('/') and not path.startswith('//'), 'Invalid path')
        require(not self.readonly or method == 'GET' or (method == 'POST' and form is not None and re.fullmatch(r'/realms/[a-zA-Z0-9_.-]{1,80}/protocol/openid-connect/token', path)), 'Mutation blocked in read-only mode')
        headers = {'Accept': 'application/json'}
        if token or self.token and form is None:
            headers['Authorization'] = 'Bearer ' + (token or self.token)
        data = None
        if form is not None:
            data = urlencode(form).encode('utf-8')
            headers['Content-Type'] = 'application/x-www-form-urlencoded'
        elif body is not None:
            data = json.dumps(body).encode('utf-8')
            headers['Content-Type'] = 'application/json'
        try:
            with self.opener.open(Request(self.base + path, data=data, headers=headers, method=method), timeout=15) as response:
                status, raw = response.status, response.read(2_000_001)
        except HTTPError as exc:
            status, raw = exc.code, exc.read(2_000_001)
        require(len(raw) <= 2_000_000, 'Response too large')
        if not raw_status:
            require(status in expected, f'{method} {path.split("?")[0]}: HTTP {status}; stop, inspect state before retry')
        try:
            result = json.loads(raw) if raw else None
        except (ValueError, UnicodeError):
            raise Blocked('Invalid provider representation') from None
        return (status, result) if raw_status else result

    def login(self, name, password):
        if iam_target.explicit() and not self._target_checked:
            discovery = self.call('/realms/master/.well-known/openid-configuration')
            require(isinstance(discovery, dict) and discovery.get('issuer') == iam_target.issuer_for(self.base, 'master'), 'Master discovery issuer mismatch')
            self._target_checked = True
        result = self.call('/realms/master/protocol/openid-connect/token', 'POST', form={'grant_type':'password','client_id':'admin-cli','username':name,'password':password})
        require(isinstance(result, dict) and isinstance(result.get('access_token'), str) and result['access_token'], 'No admin access token')
        self.token = result['access_token']
        info = self.call('/admin/serverinfo')
        require(info.get('systemInfo', {}).get('version') == '26.8.1', 'Unsupported Keycloak version')
        master_id = iam_target.expected_master_id()
        if master_id:
            master = self.call('/admin/realms/master')
            require(isinstance(master, dict) and master.get('realm') == 'master' and master.get('id') == master_id, 'Master UUID mismatch')
        return self

    def get(self, path):
        return self.call(path)

    def write(self, path, method, body=None, expected=(204,)):
        self.call(path, method, body, expected=expected)


def exact(api, path, field, value):
    rows = api.get(path + '?' + urlencode({field:value, 'exact':'true'}))
    require(isinstance(rows, list) and all(isinstance(x, dict) and x.get(field) == value and x.get('id') for x in rows) and len(rows) <= 1, 'Ambiguous exact lookup')
    return rows[0] if rows else None

def temporary(user):
    return user.get('attributes', {}).get('is_temporary_admin') == ['true']

def user_path(user):
    return '/admin/realms/master/users/' + quote(user['id'], safe='')

def verify_human(api, user):
    path = user_path(user)
    u = api.get(path)
    require(u.get('id') == user['id'] and u.get('enabled') is True and not temporary(u) and not u.get('serviceAccountClientId') and not u.get('federationLink') and not u.get('requiredActions'), 'Human identity is not a compatible permanent local administrator')
    roles = api.get(path + '/role-mappings/realm')
    require(any(r.get('name') == 'admin' for r in roles), 'Permanent administrator lacks direct master admin role')
    return u

def human(api, args, password, operator_password):
    root = '/admin/realms/master'
    current = exact(api, root+'/users', 'username', args.iam_user)
    if current is None:
        require(args.apply, 'Permanent administrator absent (would create in apply)' if args.verify else 'Permanent administrator absent')
        role = api.get(root+'/roles/admin')
        require(role.get('name') == 'admin' and role.get('id'), 'Master admin role missing')
        first = input('IAM first name: ').strip()
        last = input('IAM last name: ').strip()
        email = input('IAM email: ').strip()
        require(first and last and '@' in email, 'Profile fields required')
        # Interactive input may outlive the administrative access token.
        # Reauthenticate before mutation, never retry a failed POST.
        api.login(args.operator, operator_password)
        require(exact(api, root+'/users', 'username', args.iam_user) is None,
                'Identity appeared during input; inspect before proceeding')
        role = api.get(root+'/roles/admin')
        require(role.get('name') == 'admin' and role.get('id'), 'Master admin role missing')
        api.write(root+'/users','POST', {'username':args.iam_user,'enabled':True,'firstName':first,'lastName':last,'email':email,'credentials':[{'type':'password','value':password,'temporary':False}]}, (201,))
        current = exact(api, root+'/users','username',args.iam_user)
        require(current is not None, 'Created user not visible; inspect before retry')
        api.write(user_path(current)+'/role-mappings/realm','POST',[role])
    verify_human(api,current)
    fresh = API(args.base_url,args.ca_file,readonly=not args.apply).login(args.iam_user,password)
    verify_human(fresh,current)
    print('PASS: permanent human administrator authenticated; direct master admin role verified')
    return fresh, current


def validate_realm(name):
    require(isinstance(name, str) and re.fullmatch(r'[a-zA-Z0-9_.-]{1,80}', name) and name != 'master', 'Invalid dedicated realm')
    return name


def technical(api, args, realm_name=None, client_id=CLIENT, before_enable=None):
    realm_name = validate_realm(realm_name if realm_name is not None else legacy_realm())
    require(re.fullmatch(r"[a-zA-Z0-9_.-]{1,80}", client_id) is not None, "Invalid client identifier")
    root = '/admin/realms/'+realm_name
    realm = api.get(root)
    require(realm.get('realm') == realm_name and realm.get('enabled') is True, 'Dedicated local realm not available')
    client = exact(api,root+'/clients','clientId',client_id)
    mgmt = exact(api,root+'/clients','clientId','realm-management')
    require(mgmt is not None, 'realm-management missing')
    mg = quote(mgmt['id'],safe='')
    roles = [api.get(root+'/clients/'+mg+'/roles/'+r) for r in sorted(ROLES)]
    require({r.get('name') for r in roles} == ROLES and all(r.get('id') for r in roles), 'Role catalog mismatch')
    created = client is None
    if created:
        require(args.apply, 'Technical client absent; apply required')
        rep = {'clientId':client_id,'enabled':False,'protocol':'openid-connect','publicClient':False,'clientAuthenticatorType':'client-secret','serviceAccountsEnabled':True,'standardFlowEnabled':False,'directAccessGrantsEnabled':False,'implicitFlowEnabled':False,'authorizationServicesEnabled':False,'fullScopeAllowed':False,'redirectUris':[],'webOrigins':[],'defaultClientScopes':[],'optionalClientScopes':[],'attributes':FLAGS}
        # No role grant until inherited client scopes have been removed.
        api.write(root+'/clients','POST',rep,(201,))
        client = exact(api,root+'/clients','clientId',client_id)
        require(client is not None,'Created client not visible; inspect before retry')
        path = root+'/clients/'+quote(client['id'],safe='')
        for kind in ('default-client-scopes','optional-client-scopes'):
            for scope in api.get(path+'/'+kind):
                api.write(path+'/'+kind+'/'+quote(scope['id'],safe=''),'DELETE')
        require(api.get(path+'/protocol-mappers/models') == [], 'Unexpected dedicated mapper; stop before role grant')
        service = api.get(path+'/service-account-user')
        sp = root+'/users/'+quote(service['id'],safe='')
        api.write(sp+'/role-mappings/clients/'+mg,'POST',roles)
        api.write(path+'/scope-mappings/clients/'+mg,'POST',roles)
    path = root+'/clients/'+quote(client['id'],safe='')
    full = api.get(path)
    require(full.get('authorizationServicesEnabled') in (None,False) and not full.get('authorizationSettings'), 'Authorization services enabled')
    require(all(full.get('attributes',{}).get(k,'false') == 'false' for k in FLAGS), 'Unexpected grant capability')
    service = api.get(path+'/service-account-user')
    sp = root+'/users/'+quote(service['id'],safe='')
    mappings = api.get(sp+'/role-mappings')
    groups = mappings.get('clientMappings') or {}
    require(set(groups)=={'realm-management'} and {r['name'] for r in groups['realm-management']['mappings']} == ROLES, 'Unexpected direct service-account client roles')
    effective = api.get(sp+'/role-mappings/clients/'+mg+'/composite')
    require({r['name'] for r in effective} == ROLES, 'Unexpected effective realm-management roles')
    expected = {'enabled':not created,'publicClient':False,'standardFlowEnabled':False,'implicitFlowEnabled':False,'directAccessGrantsEnabled':False,'serviceAccountsEnabled':True,'fullScopeAllowed':False,'clientAuthenticatorType':'client-secret','protocol':'openid-connect','redirectUris':[],'webOrigins':[]}
    require(all(full.get(k)==v and type(full.get(k)) is type(v) for k,v in expected.items()), 'Client representation mismatch')
    require(all(api.get(path+'/'+k)==[] for k in ('default-client-scopes','optional-client-scopes','protocol-mappers/models')), 'Unexpected scopes or mappers')
    scope = api.get(path+'/scope-mappings')
    sm = scope.get('clientMappings') or {}
    require(set(sm)=={'realm-management'} and not scope.get('realmMappings') and {r['name'] for r in sm['realm-management']['mappings']}==ROLES, 'Unexpected scope mappings')
    require({r['name'] for r in api.get(path+'/scope-mappings/clients/'+mg+'/composite')}==ROLES, 'Unexpected effective scope mappings')
    if before_enable is not None:
        before_enable(api, path, service, mg, created)
    if created:
        api.write(path,'PUT',{'enabled':True})
    secret = api.get(path+'/client-secret').get('value')
    require(isinstance(secret,str) and secret, 'No technical credential available')
    def call(url, token=None, form=None):
        require(url.startswith(api.base+'/'), 'Unexpected verifier origin')
        return api.call(url[len(api.base):], 'POST' if form is not None else 'GET', form=form, token=token, raw_status=True)
    require(hardening.verify(api.base,secret,call=call,realm=realm_name,client_id=client_id), 'Technical verification failed; no bootstrap deletion')
    print('PASS: technical client verified; secret not printed or rotated')


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--base-url',required=True)
    p.add_argument('--ca-file')
    p.add_argument('--operator',required=True,help='Existing master administrator username')
    p.add_argument('--iam-user',required=True,help='Permanent master administrator username')
    p.add_argument('--technical',action='store_true',help='Only existing historical fixture realm')
    p.add_argument('--realm',help='Explicit historical fixture realm; use bootstrap_admin_client.py for KCI-04D')
    p.add_argument('--retire-bootstrap',metavar='USERNAME',help='Explicit deletion; requires --apply and permanent operator')
    p.add_argument('--bootstrap-id',help='Expected temporary user UUID; required for retirement')
    m=p.add_mutually_exclusive_group(required=True)
    for flag in ('dry-run','apply','verify'): m.add_argument('--'+flag,action='store_true')
    iam_target.add_arguments(p)
    a=p.parse_args()
    try:
        iam_target.configure(a, 'apply' if a.apply else 'verify' if a.verify else 'dry-run')
        a.base_url=origin(a.base_url)
        if a.technical:
            a.realm = validate_realm(a.realm if a.realm is not None else legacy_realm())
            require(a.realm == legacy_realm(), 'Use KCI-04D entry point for another realm')
        else:
            require(a.realm is None, '--realm requires --technical')
        require(sys.stdin.isatty(),'Interactive terminal required')
        require(all(re.fullmatch(r'[a-zA-Z0-9_.-]{1,80}',n) for n in (a.operator,a.iam_user)), 'Invalid username')
        require(a.iam_user not in ('admin','sixpay-m2m-admin'),'Choose distinct permanent IAM username')
        require(not a.retire_bootstrap or (a.apply and a.operator==a.iam_user and a.bootstrap_id and not a.technical and a.retire_bootstrap!=a.iam_user), 'Retirement requires separate apply as permanent operator and expected bootstrap UUID')
        if a.apply:
            require(input('Type the exact target origin to authorize IAM changes: ').strip()==a.base_url, 'Target confirmation failed')
        op=getpass.getpass(
            'Existing administrator password for '
            + a.operator + ': '
        )
        require(bool(op),'Password required')
        api=API(a.base_url,a.ca_file,readonly=not a.apply).login(a.operator,op)
        existing=exact(api,'/admin/realms/master/users','username',a.iam_user)
        if a.technical:
            realm=api.get('/admin/realms/'+a.realm)
            require(realm.get('realm')==a.realm and realm.get('enabled') is True,'Local realm absent or disabled')
        if a.dry_run:
            print('PLAN: permanent administrator '+('exists; verify before adoption' if existing else 'absent; create'))
            if existing: verify_human(api,existing)
            if a.technical:
                client=exact(api,'/admin/realms/'+a.realm+'/clients','clientId',CLIENT)
                print('PLAN: technical client '+('exists; verify without repair' if client else 'absent; create'))
            print('No administrative mutation performed')
            return 0
        if a.operator==a.iam_user:
            password=op
        else:
            require(a.operator!=a.iam_user,'Identities must differ')
            password=getpass.getpass('Permanent IAM password: ')
            require(password and password!=op,'Distinct nonempty passwords required')
            if existing is None and a.apply:
                require(len(password)>=16 and password==getpass.getpass('Confirm permanent IAM password: '),'Password mismatch or shorter than 16 characters')
        fresh,user=human(api,a,password,op)
        if a.technical: technical(fresh,a,realm_name=a.realm)
        if a.retire_bootstrap:
            old=exact(fresh,'/admin/realms/master/users','username',a.retire_bootstrap)
            if old is None:
                print('PASS: bootstrap account already absent')
            else:
                old=fresh.get(user_path(old))
                require(old['id']==a.bootstrap_id and old['id']!=user['id'] and temporary(old),'Bootstrap UUID or temporary marker mismatch')
                require(input('Type RETIRE '+a.retire_bootstrap+' to confirm: ')== 'RETIRE '+a.retire_bootstrap,'Retirement cancelled')
                fresh.login(a.iam_user,password)
                verify_human(fresh,user)
                confirmed=exact(fresh,'/admin/realms/master/users','username',a.retire_bootstrap)
                require(confirmed is not None and confirmed['id']==a.bootstrap_id,'Bootstrap identity changed during confirmation')
                confirmed=fresh.get(user_path(confirmed))
                require(confirmed['id']==a.bootstrap_id and temporary(confirmed),'Bootstrap marker changed during confirmation')
                fresh.write(user_path(confirmed),'DELETE')
                require(exact(fresh,'/admin/realms/master/users','username',a.retire_bootstrap) is None,'Bootstrap still present')
                API(a.base_url,a.ca_file,readonly=True).login(a.iam_user,password)
                print('PASS: temporary bootstrap deleted; permanent access reverified')
        return 0
    except Blocked as e:
        print('BLOCKED:',e,file=sys.stderr)
        return 2
    except (Exception,KeyboardInterrupt):
        print('BLOCKED: communication or representation error. No automatic retry; inspect state. No credentials printed.',file=sys.stderr)
        return 2

if __name__=='__main__':
    sys.exit(main())
