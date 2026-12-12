#!/usr/bin/env python3
"""E.3 local HTTP evidence. No redirects, proxies, credentials in output or retries."""
import argparse
import base64
import getpass
import json
import re
import sys
import time
import uuid
from urllib.parse import urlencode, urlsplit
from urllib.request import Request, build_opener, ProxyHandler, HTTPRedirectHandler
from urllib.error import HTTPError

SCOPES = {'payment.read','payment.initiate','payment.confirmation.read','payment.confirmation.verify','payment.confirmation.resend'}
ENT = '/internal/api/v1/administration/m2m-entitlements/'
PAY = '/api/v1/payments/'
class Stop(Exception): pass
class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs): return None
OPENER = build_opener(ProxyHandler({}), NoRedirect())

def check(ok, label):
    if not ok: raise Stop(label)

def origin(value):
    u = urlsplit(value)
    check(u.scheme in ('http','https') and u.hostname in ('localhost','127.0.0.1','::1') and not (u.username or u.password or u.query or u.fragment) and u.path in ('','/'), 'Loopback origin required')
    return value.rstrip('/')

def request(method, url, headers=None, body=None):
    h = {'Accept':'application/json', **(headers or {})}
    if isinstance(body, dict):
        body = json.dumps(body).encode(); h['Content-Type']='application/json'
    try:
        with OPENER.open(Request(url, data=body, headers=h, method=method), timeout=20) as resp:
            raw=resp.read(1024*1024+1); status=resp.status
    except HTTPError as e:
        status=e.code; raw=e.read(1024*1024+1); e.close()
    check(len(raw)<=1024*1024, 'Response exceeds limit')
    try: doc=json.loads(raw) if raw else None
    except (ValueError, UnicodeError): doc=None
    return status, doc

def expect(label, result, code):
    status, doc=result
    check(status==code, f'{label}: expected HTTP {code}, observed {status}')
    print(f'PASS {label}: HTTP {status}', flush=True)
    return doc

def claims(token):
    # Inspection only. SIXPAY validates signature, issuer and audience.
    parts=token.split('.')
    check(len(parts)==3, 'Expected JWT')
    return json.loads(base64.urlsafe_b64decode(parts[1]+'='*(-len(parts[1])%4)))

def token(issuer, client, secret, scope=None):
    fields={'grant_type':'client_credentials','client_id':client,'client_secret':secret}
    if scope is not None: fields['scope']=scope
    doc=expect('Keycloak token issuance', request('POST',issuer+'/protocol/openid-connect/token',{'Content-Type':'application/x-www-form-urlencoded'},urlencode(fields).encode()),200)
    check(isinstance(doc,dict) and isinstance(doc.get('access_token'),str) and doc.get('token_type','').lower()=='bearer','Missing bearer token')
    return doc['access_token']

def verify_claims(t, issuer, client, audience, required=None):
    c=claims(t); aud=c.get('aud',[]); aud=[aud] if isinstance(aud,str) else aud
    check(c.get('iss')==issuer and c.get('azp')==client and audience in aud and c.get('exp',0)>time.time()+10,'JWT claims or lifetime invalid')
    check(required is None or required in c.get('scope','').split(),'Expected JWT scope absent')
    return c

def policy(doc, client, partner=None, scopes=None, version=None):
    check(isinstance(doc,dict) and set(doc)=={'clientId','partnerIdentifier','desiredScopes','effectiveScopes','version','projectionStatus'},'Unexpected policy shape')
    check(doc['clientId']==client and (partner is None or doc['partnerIdentifier']==partner),'Policy ownership mismatch')
    check(doc['projectionStatus']=='CONFIRMED' and type(doc['version']) is int and doc['version']>=0,'Policy not confirmed')
    d,e=doc['desiredScopes'],doc['effectiveScopes']
    check(isinstance(d,list) and isinstance(e,list) and len(d)==len(set(d)) and len(e)==len(set(e)) and set(d)==set(e) and set(d)<=SCOPES,'Policy scope mismatch')
    check(scopes is None or set(e)==set(scopes),'Unexpected effective scopes')
    check(version is None or doc['version']==version,'Unexpected version')
    return doc

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--sixpay',default='http://localhost:8081'); p.add_argument('--keycloak',default='http://localhost:8180')
    p.add_argument('--realm',required=True); p.add_argument('--audience',default='sixpay-api')
    p.add_argument('--client',required=True); p.add_argument('--other-client',required=True)
    p.add_argument('--payment',required=True); p.add_argument('--other-payment',required=True)
    p.add_argument('--withdraw-read',action='store_true',help='Explicitly remove payment.read from dedicated owner client; no automatic restoration')
    a=p.parse_args(); mutating=False
    try:
        base=origin(a.sixpay); kc=origin(a.keycloak)
        for c in (a.client,a.other_client): check(re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9._-]{0,127}',c) and c not in ('sixpay-partner-test','sixpay-m2m-prov4c6-lab-01'),'Dedicated client ID required')
        check(a.client!=a.other_client and a.payment!=a.other_payment,'Distinct fixtures required')
        check(re.fullmatch(r'[A-Za-z0-9._-]+',a.realm) and a.realm not in ('master','production','preproduction'),'Dedicated local realm required')
        for ref in (a.payment,a.other_payment): check(re.fullmatch(r'PAY-[0-9A-HJKMNP-TV-Z]{26}',ref),'Invalid payment reference')
        check(input('Confirm isolated lab, synthetic fixtures, IAM review and actual E.1/E.2 flags (type LAB): ')=='LAB','Lab attestation absent')
        issuer=kc+'/realms/'+a.realm
        sid=getpass.getpass('Human ADMIN JSESSIONID (value only): '); xsrf=getpass.getpass('XSRF-TOKEN cookie (value only): ')
        check(sid and xsrf and not any(c in sid+xsrf for c in '\r\n;'),'Invalid cookie input')
        session={'Cookie':'JSESSIONID='+sid+'; XSRF-TOKEN='+xsrf}; admin={**session,'X-XSRF-TOKEN':xsrf}
        def get(c): return request('GET',base+ENT+c,session)
        def put(body,h=admin): return request('PUT',base+ENT+a.client,h,body)
        def read(t,ref):
            h={'X-Correlation-ID':str(uuid.uuid4())}
            if t is not None: h['Authorization']='Bearer '+t
            return request('GET',base+PAY+ref,h)
        owner=policy(expect('ADMIN policy GET',get(a.client),200),a.client)
        other=policy(expect('Other ADMIN policy GET',get(a.other_client),200),a.other_client)
        check('payment.read' in owner['effectiveScopes'] and 'payment.read' in other['effectiveScopes'],'Both fixtures need confirmed payment.read')
        expect('Anonymous GET',request('GET',base+ENT+a.client),401)
        body={'partnerIdentifier':owner['partnerIdentifier'],'scopes':sorted(owner['effectiveScopes']),'expectedVersion':owner['version'],'correlationId':str(uuid.uuid4()),'reason':'E3 negative control'}
        expect('Missing CSRF',put(body,session),403)
        expect('Invalid CSRF',put(body,{**session,'X-XSRF-TOKEN':'invalid'}),403)
        expect('Unknown field',put({**body,'unexpected':True}),400)
        expect('Wrong owner',put({**body,'partnerIdentifier':'E3-NOT-OWNER' if owner['partnerIdentifier']!='E3-NOT-OWNER' else 'E3-OTHER'},admin),409)
        expect('Stale version',put({**body,'expectedVersion':owner['version']+1}),409)
        policy(expect('Negative controls leave policy unchanged',get(a.client),200),a.client,owner['partnerIdentifier'],owner['effectiveScopes'],owner['version'])
        secret=getpass.getpass('Owner client secret: '); other_secret=getpass.getpass('Other client secret: ')
        t=token(issuer,a.client,secret,'payment.read'); other_t=token(issuer,a.other_client,other_secret,'payment.read')
        verify_claims(t,issuer,a.client,a.audience,'payment.read'); verify_claims(other_t,issuer,a.other_client,a.audience,'payment.read')
        expect('Missing JWT',read(None,a.payment),401); expect('Invalid JWT',read('invalid',a.payment),401)
        for label,tok,ref in [('Owner reads own payment',t,a.payment),('Other reads own payment',other_t,a.other_payment)]:
            doc=expect(label,read(tok,ref),200); check(isinstance(doc,dict) and doc.get('paymentReference')==ref,'Wrong payment response')
        expect('Other cannot read owner payment',read(other_t,a.payment),404)
        expect('Owner cannot read other payment',read(t,a.other_payment),404)
        # Negative bearer/session checks are performed with a real Keycloak JWT.
        bearer_status,_=request('GET',base+ENT+a.client,{'Authorization':'Bearer '+t})
        check(bearer_status in (401,403),'Bearer without human session was not denied')
        print(f'PASS Bearer without human session: HTTP {bearer_status}')
        expect('Mixed session bearer without CSRF',put(body,{**session,'Authorization':'Bearer '+t}),403)
        mixed_status,_=put(body,{**admin,'Authorization':'Bearer '+t})
        check(mixed_status in (401,403),'Mixed session bearer with CSRF was not denied')
        print(f'PASS Mixed session bearer with CSRF: HTTP {mixed_status}')
        policy(expect('Pre-withdrawal policy unchanged',get(a.client),200),a.client,owner['partnerIdentifier'],owner['effectiveScopes'],owner['version'])
        if not a.withdraw_read:
            print('PARTIAL: withdrawal/replay not run; no mutation requested.'); return 2
        check(input('Remove payment.read from dedicated OWNER client (type WITHDRAW): ')=='WITHDRAW','Withdrawal not confirmed')
        # Obtain a fresh token BEFORE withdrawal and prove it works on the real payment.
        t=token(issuer,a.client,secret,'payment.read'); c=verify_claims(t,issuer,a.client,a.audience,'payment.read')
        check(c['exp']>time.time()+60,'Token lifetime too short for withdrawal proof')
        expect('Same-token baseline',read(t,a.payment),200)
        target=set(owner['effectiveScopes'])-{'payment.read'}
        cmd={**body,'scopes':sorted(target),'correlationId':str(uuid.uuid4()),'reason':'E3 controlled payment.read withdrawal'}
        mutating=True
        print('WITHDRAW correlation='+cmd['correlationId'],flush=True)
        result=policy(expect('Confirmed withdrawal',put(cmd),200),a.client,owner['partnerIdentifier'],target,owner['version']+1)
        check(c['exp']>time.time()+10,'Original JWT expired or too close to expiry; cannot prove withdrawal')
        expect('Same unexpired JWT denied',read(t,a.payment),403)
        check(c['exp']>time.time(),'Original JWT expired during proof')
        replay=policy(expect('Identical confirmed replay',put(cmd),200),a.client,owner['partnerIdentifier'],target,result['version'])
        expect('Changed replay rejected',put({**cmd,'reason':'E3 changed replay'}),409)
        policy(expect('Final policy',get(a.client),200),a.client,owner['partnerIdentifier'],target,result['version'])
        other_t=token(issuer,a.other_client,other_secret,'payment.read')
        verify_claims(other_t,issuer,a.other_client,a.audience,'payment.read')
        expect('Other client unaffected',read(other_t,a.other_payment),200)
        print('PASS automated E3 subset; owner payment.read REMOVED. No restoration. IAM, audit/provider readback, concurrency and other manual evidence remain required.')
        return 0
    except (Stop, OSError, ValueError, TypeError, KeyError, EOFError, KeyboardInterrupt) as exc:
        print('FAIL: '+(str(exc) if isinstance(exc,Stop) else type(exc).__name__),file=sys.stderr)
        if mutating: print('STOP: withdrawal may have changed state; inspect Security and Keycloak, no retry or automatic restoration.',file=sys.stderr)
        return 1
if __name__=='__main__': sys.exit(main())
