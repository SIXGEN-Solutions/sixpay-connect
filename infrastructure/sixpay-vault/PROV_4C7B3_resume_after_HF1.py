#!/usr/bin/env python3
"""SIXPAY PROV-4C.7B.3, 0faa910e25b01edf4de9c050553827d897e1bf8e.
Local isolated lab only. Standard library. No repository, Vault or historical client writes.
No retry of mutations. Never prints tokens, credentials, raw HTTP responses or cookies.
"""
import argparse
import base64
import datetime as dt
import getpass
import hashlib
import http.cookiejar
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

REF = '0faa910e25b01edf4de9c050553827d897e1bf8e'
HISTORICAL = 'sixpay-m2m-prov4c6-lab-01'
SCOPES = ('payment.read', 'payment.initiate', 'payment.confirmation.read',
          'payment.confirmation.verify', 'payment.confirmation.resend')
TESTS = {1:'Provisionnement', 2:'Mapper et configuration', 3:'Roles effectifs',
         4:'Token avant activation', 5:'Activation', 6:'Token apres activation',
         7:'Claims JWT', 8:'Payment sans scope', 9:'Audience incorrecte',
         10:'Demandes de scopes non accordes', 11:'Client historique inchange'}

class Stop(Exception): pass
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None

def check(condition, message):
    if not condition:
        raise Stop(message)

def local_base(value):
    u = urllib.parse.urlsplit(value)
    if (u.scheme not in ('http','https') or u.hostname not in ('localhost','127.0.0.1','::1')
            or u.username or u.password or u.query or u.fragment or u.path not in ('','/')):
        raise argparse.ArgumentTypeError('URL loopback uniquement, sans chemin ni credentials')
    return value.rstrip('/')

def request(opener, base, path, method='GET', data=None, token=None, csrf=None, form=False):
    headers = {'Accept':'application/json'}
    if token: headers['Authorization'] = 'Bearer ' + token
    if csrf: headers['X-XSRF-TOKEN'] = csrf
    body = None
    if data is not None:
        if form:
            body = urllib.parse.urlencode(data).encode()
            headers['Content-Type'] = 'application/x-www-form-urlencoded'
        else:
            body = json.dumps(data).encode()
            headers['Content-Type'] = 'application/json'
    req = urllib.request.Request(base+path, data=body, headers=headers, method=method)
    try:
        with opener.open(req, timeout=20) as res:
            status, raw = res.status, res.read(4_000_001)
    except urllib.error.HTTPError as e:
        status, raw = e.code, e.read(4_000_001)
        e.close()
    except (urllib.error.URLError, TimeoutError, OSError):
        raise Stop('Transport indisponible ou resultat inconnu; aucune repetition automatique') from None
    check(len(raw) <= 4_000_000, 'Reponse trop grande')
    try: payload = json.loads(raw) if raw else None
    except (ValueError, UnicodeError): payload = None
    return status, payload

def jwt_claims(token):
    try:
        parts = token.split('.')
        check(len(parts)==3 and all(parts), 'Format JWT inattendu')
        p = parts[1]
        claims = json.loads(base64.urlsafe_b64decode(p+'='*(-len(p)%4)))
        check(isinstance(claims,dict), 'Claims JWT invalides')
        return claims
    except (ValueError, UnicodeError, TypeError):
        raise Stop('JWT illisible') from None

def audiences(claims):
    a = claims.get('aud', [])
    if isinstance(a,str): return {a}
    check(isinstance(a,list) and all(isinstance(x,str) for x in a), 'Claim aud invalide')
    return set(a)

def scope_set(claims):
    s = claims.get('scope','')
    check(isinstance(s,str), 'Claim scope invalide')
    return set(s.split())

def claims_roles(claims):
    realm = claims.get('realm_access', {})
    clients = claims.get('resource_access', {})
    check(isinstance(realm,dict) and isinstance(clients,dict), 'Claims roles invalides')
    check(isinstance(realm.get('roles',[]),list), 'Roles realm invalides')
    check(all(isinstance(v,dict) and isinstance(v.get('roles',[]),list) for v in clients.values()), 'Roles client invalides')
    return bool(realm.get('roles') or any(v.get('roles') for v in clients.values()))

def secret(name,prompt):
    value = os.getenv(name) or getpass.getpass(prompt)
    check(bool(value), 'Credential obligatoire absent')
    return value

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--sixpay-url', type=local_base, default='http://127.0.0.1:8080')
    p.add_argument('--keycloak-url', type=local_base, default='http://127.0.0.1:8180')
    p.add_argument('--realm', default='sixpay-m2m-local', choices=['sixpay-m2m-local'])
    p.add_argument('--issuer', default='http://localhost:8180/realms/sixpay-m2m-local')
    p.add_argument('--audience', default='sixpay-api')
    p.add_argument('--partner', default='TRESOR-INS-2026')
    p.add_argument('--client-id', default='sixpay-m2m-prov4c7b3-lab-01')
    p.add_argument('--admin-client-id', default='sixpay-m2m-admin')
    p.add_argument('--username', default=os.getenv('SIXPAY_LAB_ADMIN_USERNAME','admin'))
    p.add_argument('--wrong-audience-token', action='store_true', help='Saisir un JWT signe du meme issuer, audience differente, provenant d un autre client de test')
    p.add_argument('--report', type=Path, help='Rapport JSON expurge, nouveau fichier uniquement')
    modes=p.add_mutually_exclusive_group(required=True)
    modes.add_argument('--dry-run', action='store_true')
    modes.add_argument('--execute', action='store_true', help='Autorise reprise du seul client atteste puis activation si controles satisfaits')
    a=p.parse_args()
    if not re.fullmatch(r'sixpay-m2m-prov4c7b3-[a-zA-Z0-9._-]{1,80}',a.client_id) or a.client_id in (HISTORICAL,a.admin_client_id):
        p.error('client-id reserve au nouveau lot B3')
    if a.client_id != 'sixpay-m2m-prov4c7b3-lab-01' or a.partner != 'TRESOR-INS-2026':
        p.error('Reprise reservee au client et partenaire attestes')
    if not re.fullmatch(r'[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}',a.admin_client_id): p.error('admin-client-id invalide')
    if a.audience != 'sixpay-api' or a.issuer != 'http://localhost:8180/realms/sixpay-m2m-local': p.error('Audience/issuer differents du laboratoire atteste')
    if a.report and a.report.exists(): p.error('Le rapport existe deja; aucun ecrasement')
    print('PROV-4C.7B.3 | reference',REF)
    print('SIXPAY:',a.sixpay_url,'| Keycloak:',a.keycloak_url,'| realm:',a.realm)
    print('Client a reprendre:',a.client_id,'| partenaire:',a.partner,'| audience:',a.audience)
    print('Issuer attendu:',a.issuer)
    if a.dry_run:
        print('[PLAN] Reprise du client existant avec verification des deux UUID et confirmation SQL manuelle')
        for i,name in TESTS.items(): print(f'[PLAN] B3-{i:02d} {name}')
        print('Aucun appel HTTP, aucune mutation, aucun fichier ecrit.')
        return 0
    statuses={f'B3-{i:02d}':{'status':'NOT_RUN','test':name} for i,name in TESTS.items()}
    def mark(i,state,note):
        statuses[f'B3-{i:02d}'].update(status=state,note=note)
        print(f'[{state}] B3-{i:02d} {TESTS[i]}: {note}',flush=True)
    current=0
    snapshot=None
    mutation=False
    kc=urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect())
    jar=http.cookiejar.CookieJar()
    sf=urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect(),urllib.request.HTTPCookieProcessor(jar))
    pay=urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect())
    realm='/admin/realms/'+a.realm
    tokenpath='/realms/'+a.realm+'/protocol/openid-connect/token'
    adm=None
    def token(client,credential,scope=None):
        d={'grant_type':'client_credentials','client_id':client,'client_secret':credential}
        if scope is not None: d['scope']=scope
        return request(kc,a.keycloak_url,tokenpath,'POST',d,form=True)
    def extract_token(response):
        code,body=response
        check(code==200 and isinstance(body,dict) and isinstance(body.get('access_token'),str) and body['access_token'],f'Token non obtenu (HTTP {code})')
        return body['access_token']
    def get(path):
        code,data=request(kc,a.keycloak_url,path,token=adm)
        check(code==200,f'Lecture Keycloak impossible (HTTP {code})')
        return data
    def lookup(client):
        items=get(realm+'/clients?'+urllib.parse.urlencode({'clientId':client,'search':'false'}))
        check(isinstance(items,list),'Liste clients invalide')
        matches=[x for x in items if isinstance(x,dict) and x.get('clientId')==client]
        check(len(matches)<=1,'ClientId non unique')
        if not matches: return None
        uid=matches[0].get('id')
        check(isinstance(uid,str) and re.fullmatch(r'[a-zA-Z0-9-]{16,64}',uid),'UUID Keycloak invalide')
        result=get(realm+'/clients/'+uid)
        check(isinstance(result,dict) and result.get('clientId')==client and result.get('id')==uid,'Identite Keycloak divergente')
        return result
    def config(client):
        c=lookup(client)
        check(c is not None,'Client absent')
        path=realm+'/clients/'+c['id']
        m=get(path+'/protocol-mappers/models')
        d=get(path+'/default-client-scopes'); o=get(path+'/optional-client-scopes')
        check(all(isinstance(x,list) for x in (m,d,o)),'Representation Keycloak invalide')
        return c,m,d,o
    def historical_snapshot():
        c,m,d,o=config(HISTORICAL)
        # Only configuration fingerprint, never the client secret or raw representation.
        c={k:v for k,v in c.items() if k not in ('secret','registrationAccessToken','access')}
        def stable(items): return sorted(items,key=lambda x:json.dumps(x,sort_keys=True))
        return hashlib.sha256(json.dumps([c,stable(m),stable(d),stable(o)],sort_keys=True).encode()).hexdigest()
    def verify_config(enabled):
        c,m,d,o=config(a.client_id)
        expected={'enabled':enabled,'publicClient':False,'serviceAccountsEnabled':True,
                  'fullScopeAllowed':False,'standardFlowEnabled':False,'implicitFlowEnabled':False,
                  'directAccessGrantsEnabled':False}
        for k,v in expected.items(): check(c.get(k) is v,'Configuration divergente: '+k)
        check((c.get('authorizationServicesEnabled') is None or c.get('authorizationServicesEnabled') is False) and c.get('authorizationSettings') is None,'Authorization Services non conforme')
        check(c.get('id')=='4efbb541-6aa5-42f2-8c74-dac56b7e846f','UUID client different de celui atteste')
        check(c.get('protocol')=='openid-connect','Protocole divergent')
        check(c.get('attributes',{}).get('sixpay.prov2.managed')=='true','Ownership absent')
        check(not d and not o,'Scopes clients non vides')
        check(len(m)==1 and isinstance(m[0],dict),'Mapper absent ou multiple')
        m=m[0]
        check(m.get('name')=='sixpay-api-audience' and m.get('protocol')=='openid-connect' and m.get('protocolMapper')=='oidc-audience-mapper','Mapper divergent')
        cfg=m.get('config',{})
        check(cfg.get('included.custom.audience')==a.audience and cfg.get('access.token.claim')=='true' and cfg.get('id.token.claim')=='false','Configuration audience divergente')
        check(m.get('id')=='84429eac-f5c1-446c-ab02-eda09399237a','UUID mapper different de celui atteste')
        optional={'introspection.token.claim':'true','userinfo.token.claim':'false','lightweight.claim':'false'}
        check(set(cfg)<=({'included.custom.audience','access.token.claim','id.token.claim'} | set(optional)), 'Propriete mapper inconnue ou audience client supplementaire')
        check(all(k not in cfg or cfg[k]==v for k,v in optional.items()),'Configuration optionnelle mapper divergente')
        return c
    def csrf():
        cookies=[c.value for c in jar if c.name=='XSRF-TOKEN']
        check(bool(cookies),'Cookie XSRF-TOKEN absent')
        return urllib.parse.unquote(cookies[-1])
    def admin_post(path,enabled):
        nonlocal mutation
        correlation=('prov4c7b3-1b1269e114df4ef5bbf086da4fe10601' if not enabled else 'prov4c7b3-'+uuid.uuid4().hex)
        mutation=True
        code,data=request(sf,a.sixpay_url,path,'POST',{'clientId':a.client_id,'partnerIdentifier':a.partner,'correlationId':correlation},csrf=csrf())
        check(code==200,f'Commande SIXPAY HTTP {code}; ne pas rejouer automatiquement; correlation={correlation}')
        check(isinstance(data,dict) and data.get('clientId')==a.client_id and data.get('partnerIdentifier')==a.partner and data.get('keycloakEnabled') is enabled and data.get('machineAssociationEnabled') is enabled,'Postconditions SIXPAY non confirmees')
        return correlation
    payment='/api/v1/payments/PAY-'+'0'*26
    def payment_status(t): return request(pay,a.sixpay_url,payment,token=t)[0]
    try:
        print('[INFO] Reprise du client existant, puis activation seulement apres verification. Aucun nettoyage automatique.')
        check(input('Confirmer laboratoire isole et runtime au SHA attendu (taper LAB): ').strip()=='LAB','Execution non confirmee')
        admin_secret=secret('SIXPAY_ADMINISTRATION_KEYCLOAK_ADMIN_CLIENT_SECRET','Secret admin Keycloak (masque): ')
        adm=extract_token(token(a.admin_client_id,admin_secret)); del admin_secret
        snapshot=historical_snapshot()
        verify_config(False)
        check(input('Confirmer les 3 requetes SQL a zero ligne, tests Maven verts, absence de workers concurrents et intention du partenaire TRESOR-INS-2026 (taper REPRISE): ').strip()=='REPRISE','Reprise non autorisee')
        pwd=secret('SIXPAY_LAB_ADMIN_PASSWORD','Mot de passe ADMIN SIXPAY (masque): ')
        code,_=request(sf,a.sixpay_url,'/api/v1/auth/login','POST',{'username':a.username,'password':pwd}); del pwd
        check(code==200,f'Login SIXPAY HTTP {code}')
        code,me=request(sf,a.sixpay_url,'/api/v1/auth/me')
        check(code==200 and isinstance(me,dict) and me.get('authenticated') is True and any(x in me.get('roles',[]) for x in ('ADMIN','ROLE_ADMIN')) and me.get('passwordChangeRequired') is False,'Session ADMIN non confirmee')
        csrf()
        check(payment_status(None)==401,'Route M2M sans token ne retourne pas 401; verifier runtime et profil')
        print('[PASS] Preflight: session ADMIN, CSRF, route M2M, client et mapper existants conformes, UUID attestes.')
        current=1
        corr=admin_post('/internal/api/v1/administration/m2m-provisioning',False)
        mark(1,'PASS','HTTP 200, deux ressources desactivees; correlation='+corr)
        current=2
        c=verify_config(False)
        mark(2,'PASS','Client et mapper UUID inchanges, aucun scope client, flux restrictifs')
        current=3
        # Read-only diagnostic. Default realm roles may exist even with empty scopes.
        # Without an approved role allowlist, any assigned role is REVIEW, not implicit approval.
        try:
            account=get(realm+'/clients/'+c['id']+'/service-account-user')
            uid=account.get('id') if isinstance(account,dict) else None
            check(isinstance(uid,str) and re.fullmatch(r'[a-zA-Z0-9-]{16,128}',uid),'Service account non identifiable')
            userpath=realm+'/users/'+uid
            roles=get(userpath+'/role-mappings/realm/composite')
            groups=get(userpath+'/groups?first=0&max=1')
            check(isinstance(roles,list) and isinstance(groups,list),'Roles/groupes illisibles')
            count=len(roles)
            # Enumerate visible clients and composite client-role mappings, no mutations.
            offset=0; seen=set()
            while True:
                page=get(realm+'/clients?'+urllib.parse.urlencode({'first':offset,'max':100}))
                check(isinstance(page,list),'Liste clients illisible')
                for item in page:
                    cid=item.get('id') if isinstance(item,dict) else None
                    check(isinstance(cid,str) and re.fullmatch(r'[a-zA-Z0-9-]{16,64}',cid) and cid not in seen,'Pagination clients invalide')
                    seen.add(cid)
                    cr=get(userpath+'/role-mappings/clients/'+cid+'/composite')
                    check(isinstance(cr,list),'Roles client illisibles')
                    count+=len(cr)
                if len(page)<100: break
                offset+=len(page)
                check(offset<10000,'Inventaire roles incomplet')
            if count or groups: mark(3,'REVIEW','Roles/groupes observes; comparaison avec politique IAM approuvee requise')
            else: mark(3,'PASS','Aucun role composite ni groupe visible; couverture limitee aux droits de lecture admin')
        except Stop:
            mark(3,'BLOCKED','Lecture roles/groupes incomplete; controle IAM manuel requis, aucun privilege ajoute')
        current=4
        response=get(realm+'/clients/'+c['id']+'/client-secret')
        credential=response.get('value') if isinstance(response,dict) else None
        check(isinstance(credential,str) and bool(credential),'Secret du nouveau client non accessible; aucune rotation')
        code,body=token(a.client_id,credential)
        check(code in (400,401) and isinstance(body,dict) and body.get('error') in ('invalid_client','unauthorized_client','invalid_grant'),'Refus token avant activation non demontre')
        mark(4,'PASS',f'Token refuse HTTP {code}')
        current=5
        check(statuses['B3-03']['status']=='PASS','Roles non attestes: activation suspendue; examiner la politique IAM avant reprise')
        verify_config(False)
        corr=admin_post('/internal/api/v1/administration/m2m-lifecycle/activations',True)
        verify_config(True)
        mark(5,'PASS','HTTP 200, deux ressources activees et mapper conforme; correlation='+corr)
        current=6
        t=extract_token(token(a.client_id,credential))
        mark(6,'PASS','Token client_credentials obtenu, non affiche')
        current=7
        claims=jwt_claims(t)
        check(claims.get('iss')==a.issuer and audiences(claims)=={a.audience} and claims.get('azp')==a.client_id,'iss/aud/azp divergents')
        check(isinstance(claims.get('exp'),(int,float)) and claims['exp']>time.time(),'Token expire ou exp absent')
        check(not scope_set(claims).intersection(SCOPES) and not any(s.startswith('payment.') for s in scope_set(claims)),'Scope Payment inattendu')
        check(not claims_roles(claims),'Roles presents dans le JWT; controle IAM requis')
        mark(7,'PASS','Claims conformes; signature a confirmer par SIXPAY au scenario B3-08')
        current=8
        check(payment_status(t)==403,'JWT sans scope ne retourne pas HTTP 403')
        mark(8,'PASS','HTTP 403 sur GET Payment; aucune operation financiere')
        current=9
        if a.wrong_audience_token:
            wrong=getpass.getpass('JWT signe du meme issuer et audience differente (masque): ')
            wc=jwt_claims(wrong)
            check(wc.get('iss')==a.issuer and a.audience not in audiences(wc) and isinstance(wc.get('exp'),(int,float)) and wc['exp']>time.time(),'JWT negatif non admissible')
            # Introspection must confirm the genuine token; use its own client credentials, not the lab or historical client.
            neg_client=wc.get('azp')
            check(isinstance(neg_client,str) and neg_client not in (a.client_id,a.admin_client_id,HISTORICAL,'sixpay-partner-test'),'Utiliser un autre client de test isole')
            neg_secret=getpass.getpass('Secret du client negatif isole (masque): ')
            sc,ic=request(kc,a.keycloak_url,'/realms/'+a.realm+'/protocol/openid-connect/token/introspect','POST',{'token':wrong,'client_id':neg_client,'client_secret':neg_secret},form=True)
            del neg_secret
            check(sc==200 and isinstance(ic,dict) and ic.get('active') is True,'Authenticite du token negatif non demontree')
            check(payment_status(wrong)==401,'Audience invalide ne retourne pas HTTP 401')
            mark(9,'PASS','Token actif, meme issuer, audience differente: HTTP 401')
        else: mark(9,'BLOCKED','Fournir un JWT authentique negatif avec --wrong-audience-token lors d un nouveau test isole')
        current=10
        for scope in SCOPES:
            code,data=token(a.client_id,credential,scope)
            if code==400 and isinstance(data,dict) and data.get('error')=='invalid_scope': continue
            check(code==200 and isinstance(data,dict) and isinstance(data.get('access_token'),str),'Demande scope non concluante: '+scope)
            st=data['access_token']; cc=jwt_claims(st)
            check(cc.get('iss')==a.issuer and a.audience in audiences(cc) and cc.get('azp')==a.client_id,'JWT scope invalide')
            check(not any(s.startswith('payment.') for s in scope_set(cc)) and not claims_roles(cc),'Permission inattendue: '+scope)
            check(payment_status(st)==403,'Token issu de demande scope ne retourne pas 403')
        mark(10,'PASS','Les cinq scopes Payment refuses ou absents du JWT; aucun droit accorde')
        del credential,t,claims
    except (Stop,KeyboardInterrupt) as e:
        msg=str(e) if isinstance(e,Stop) else 'Interruption operateur'
        if current: mark(current,'FAIL',msg)
        else: print('[BLOCKED] Preflight:',msg)
        if mutation: print('[INFO] Etat local potentiellement partiel; examiner avant toute nouvelle commande. Aucun retry, rollback ou suppression automatique.')
    except Exception as e:
        # Avoid raw exception details (may include HTTP request or secret).
        if current: mark(current,'FAIL','Erreur inattendue: '+type(e).__name__)
        else: print('[BLOCKED] Preflight: '+type(e).__name__)
    finally:
        if snapshot is not None:
            try:
                check(historical_snapshot()==snapshot,'Empreinte configuration historique divergente')
                mark(11,'PASS','Empreinte configuration historique identique; secret/Vault non lus')
            except Exception:
                mark(11,'BLOCKED','Empreinte historique non confirmee ou divergente; controle manuel requis')
        summary={'reference':REF,'timestamp_utc':dt.datetime.now(dt.timezone.utc).isoformat(),'client_id':a.client_id,'partner':a.partner,'tests':statuses,'result':'PASS' if all(v['status']=='PASS' for v in statuses.values()) else 'INCOMPLETE_OR_FAILED'}
        print('RESULT:',summary['result'])
        if a.report:
            try:
                with a.report.open('x',encoding='utf-8') as f: json.dump(summary,f,indent=2,ensure_ascii=False)
                print('Rapport expurge ecrit.')
            except OSError: print('[BLOCKED] Rapport non ecrit; aucun ecrasement'); return 2
    return 0 if summary['result']=='PASS' else 2

if __name__=='__main__': sys.exit(main())
