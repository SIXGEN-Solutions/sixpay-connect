#!/usr/bin/env python3
"""PROV-4C.7B.2 — partial, local-only audience foundation patch.
Requires Python 3.9+. No network, Git commands, gates or provider calls.
Does not resolve durable provisioning ownership/concurrency (D12).
"""
import argparse
import difflib
import hashlib
import os
from pathlib import Path
import tempfile
from datetime import datetime, timezone

A = 'backend/administration/src/main/java/com/sixpay/administration/'
T = 'backend/administration/src/test/java/com/sixpay/administration/'
B = 'backend/bootstrap/src/main/'
C = 'documentation/contracts/'
PATCHES = {}

def edit(path, sha, pairs):
    PATCHES[path] = (sha, pairs)

def blob(data):
    return hashlib.sha1(b'blob '+str(len(data)).encode()+b'\0'+data).hexdigest()

edit(A+'infrastructure/keycloak/KeycloakM2mAdminSettings.java','2099b090b9d7c822defbcae28606939f24e585e8',[
('String adminClientId, String adminClientSecret) {','String adminClientId, String adminClientSecret, String audience) {\n    public KeycloakM2mAdminSettings(URI baseUri, String realm, String adminClientId, String adminClientSecret) {\n        this(baseUri, realm, adminClientId, adminClientSecret, "sixpay-api");\n    }'),
('if (realm == null ||','if (audience == null || audience.isBlank() || !audience.equals(audience.strip())\n                || audience.chars().anyMatch(Character::isISOControl) || realm == null ||')])
edit(A+'infrastructure/keycloak/KeycloakM2mAdminConfiguration.java','41c9105f02df87614369c3ccf4f9725eed1e001f',[
('String secret) {\n        URI uri;', 'String secret,\n            @Value("${sixpay.administration.keycloak.audience:${SIXPAY_M2M_AUDIENCE:sixpay-api}}") String audience) {\n        URI uri;'),
('new KeycloakM2mAdminSettings(uri, realm, clientId, secret)', 'new KeycloakM2mAdminSettings(uri, realm, clientId, secret, audience)')])
edit(B+'resources/application-m2m-local.yml','b1544dbfded637592cc437aae81243cbdcf5e251',[
('sixpay:\n','sixpay:\n  administration:\n    keycloak:\n      audience: ${SIXPAY_M2M_AUDIENCE:sixpay-api}\n')])
edit(B+'java/com/sixpay/bootstrap/integration/partner/PartnerM2mProvisioningWiringConfiguration.java','bfa44e591f5d12c574fd81f73063b9110c083495',[
('            CurrentUserProvider users) {','            CurrentUserProvider users,\n            @org.springframework.beans.factory.annotation.Value("${sixpay.administration.keycloak.audience:${SIXPAY_M2M_AUDIENCE:sixpay-api}}") String administrationAudience,\n            @org.springframework.beans.factory.annotation.Value("${sixpay.security.m2m.audience:${SIXPAY_M2M_AUDIENCE:sixpay-api}}") String securityAudience) {\n        if (administrationAudience.isBlank() || !administrationAudience.equals(securityAudience))\n            throw new IllegalStateException("M2M audience configuration mismatch");')])
edit(A+'application/port/output/KeycloakM2mClientAdministrationPort.java','675f3579cbcaf8ee5f251419b9173d74292af437',[
('    KeycloakM2mClientView createDisabled','    /** Read-only audience and restricted-client configuration verification. */\n    default boolean isAudienceCompliant(String clientId) { return false; }\n    KeycloakM2mClientView createDisabled')])
# Atomic client creation includes its dedicated mapper in the same representation.
# Existing clients without the mapper are blocked rather than silently modified.
helper = '''    private static final String AUDIENCE_MAPPER = "sixpay-api-audience";

    private Map<String, Object> audienceMapper() {
        return Map.of("name", AUDIENCE_MAPPER, "protocol", "openid-connect",
                "protocolMapper", "oidc-audience-mapper", "config", Map.of(
                    "included.custom.audience", settings.audience(),
                    "access.token.claim", "true", "id.token.claim", "false"));
    }

    private boolean restricted(Map<String, Object> client) {
        return owned(client) && "openid-connect".equals(client.get("protocol"))
                && Boolean.FALSE.equals(client.get("publicClient"))
                && Boolean.TRUE.equals(client.get("serviceAccountsEnabled"))
                && Boolean.FALSE.equals(client.get("fullScopeAllowed"))
                && Boolean.FALSE.equals(client.get("standardFlowEnabled"))
                && Boolean.FALSE.equals(client.get("implicitFlowEnabled"))
                && Boolean.FALSE.equals(client.get("directAccessGrantsEnabled"))
                && Boolean.FALSE.equals(client.get("authorizationServicesEnabled"))
                && List.of().equals(client.get("defaultClientScopes"))
                && List.of().equals(client.get("optionalClientScopes"));
    }

    private boolean audienceCompliant(Map<String, Object> client, String token) {
        if (!restricted(client)) return false;
        if (!(client.get("id") instanceof String uuid) || !uuid.matches("[a-zA-Z0-9-]{16,64}"))
            return false;
        try {
            List<?> mappers = http.get().uri(adminClientsPath() + "/" + uuid + "/protocol-mappers/models")
                    .headers(h -> h.setBearerAuth(token)).retrieve().body(List.class);
            if (mappers == null || mappers.size() != 1 || !(mappers.getFirst() instanceof Map<?, ?> mapper))
                return false;
            if (!AUDIENCE_MAPPER.equals(mapper.get("name")) || !"openid-connect".equals(mapper.get("protocol"))
                    || !"oidc-audience-mapper".equals(mapper.get("protocolMapper"))
                    || !(mapper.get("config") instanceof Map<?, ?> config)) return false;
            return settings.audience().equals(config.get("included.custom.audience"))
                    && "true".equals(config.get("access.token.claim"))
                    && "false".equals(config.get("id.token.claim"))
                    && !config.containsKey("included.client.audience")
                    && config.keySet().stream().allMatch(k -> List.of("included.custom.audience",
                        "access.token.claim", "id.token.claim").contains(k));
        } catch (RestClientResponseException ex) { throw classified(ex); }
          catch (RestClientException ex) { throw failure(KeycloakM2mAdminException.Category.PROVIDER_FAILURE); }
    }

    @Override public boolean isAudienceCompliant(String clientId) {
        String id = validClientId(clientId);
        if (id.equals(settings.adminClientId())) return false;
        String token = accessToken();
        var client = lookup(id, token);
        return client != null && audienceCompliant(client, token);
    }

    private KeycloakM2mClientView confirmedDisabled(Map<String, Object> client, String token) {
        if (!Boolean.FALSE.equals(client.get("enabled")) || !audienceCompliant(client, token))
            throw failure(KeycloakM2mAdminException.Category.CONFLICT);
        return view(client);
    }

'''
edit(A+'infrastructure/keycloak/KeycloakM2mClientAdministrationAdapter.java','6ae7d1ffb56102a1ebb18fcdc09858ea1dd618b3',[
('    private String accessToken() {',helper+'    private String accessToken() {'),
('            return view(existing);\n        }\n        Map<String, Object> body', '            return confirmedDisabled(existing, token);\n        }\n        Map<String, Object> body'),
('        body.put("attributes", Map.of(MARKER, "true"));','        body.put("attributes", Map.of(MARKER, "true"));\n        body.put("protocolMappers", List.of(audienceMapper()));'),
# only three occurrences in createDisabled; disable also contains same line so scoped transform below
('        return view(reloaded);\n    }\n\n    @Override public KeycloakM2mClientView disable','        return confirmedDisabled(reloaded, token);\n    }\n\n    @Override public KeycloakM2mClientView disable'),
('        if (Boolean.TRUE.equals(existing.get("enabled"))) return view(existing);','        if (!audienceCompliant(existing, token))\n            throw failure(KeycloakM2mAdminException.Category.CONFLICT);\n        if (Boolean.TRUE.equals(existing.get("enabled"))) return view(existing);'),
('if (verified == null || !owned(verified) || !Boolean.TRUE.equals(verified.get("enabled")))','if (verified == null || !Boolean.TRUE.equals(verified.get("enabled")) || !audienceCompliant(verified, token))')])
edit(A+'application/service/PartnerM2mActivationService.java','fd1f73f1785e04cdb101deee378aa71ca83a1e12',[
('                var enabled = keycloak.enable(client);','                if (!keycloak.isAudienceCompliant(client))\n                    throw new IllegalStateException("Keycloak audience not confirmed");\n                var enabled = keycloak.enable(client);'),
('if (!remote.enabled() || !client.equals(remote.clientId()))','if (!remote.enabled() || !client.equals(remote.clientId()) || !keycloak.isAudienceCompliant(client))'),
('if (!kc.enabled() || !link.enabled() || !partner.equals(link.partnerIdentifier()))','if (!kc.enabled() || !link.enabled() || !partner.equals(link.partnerIdentifier())\n                || identities.isEmergencyRevoked(client) || !keycloak.isAudienceCompliant(client))')])
edit(A+'application/service/PartnerM2mRecoveryCompletionService.java','985deed9fdf8d3567bd9504f8f12165eff1f67b3',[
('|| !keycloak.isOwnedEnabledAndScopeRestricted(client))','|| !keycloak.isOwnedEnabledAndScopeRestricted(client)\n                || !keycloak.isAudienceCompliant(client) || identities.isEmergencyRevoked(client))')])
edit(A+'application/service/PartnerM2mRecoveryAssessmentService.java','625d04fe7cd63436553233d1324c87e4442ec184',[
('} else if (remote != ResourceState.ENABLED || security != ResourceState.ENABLED) {','} else if (remote != ResourceState.ENABLED || security != ResourceState.ENABLED\n                || !keycloak.isAudienceCompliant(client) || identities.isEmergencyRevoked(client)) {')])
# Do not claim full provisioning safety: D12 remains unresolved. Reserve the local
# association first using the existing Security use case, before provider mutation.
# This is intentionally NOT applied: it changes approved workflow semantics.
edit(A+'application/service/PartnerM2mProvisioningService.java','a53d3bcd85b5b96b8200ed963b7e21e92e2f021e',[
('        // createDisabled checks existing client ownership','        if (machineIdentities.isEmergencyRevoked(clientId))\n            throw new IllegalStateException("Emergency-revoked client cannot be provisioned");\n\n        // createDisabled checks existing client ownership'),
('if (!clientId.equals(remote.clientId()) || remote.enabled())','if (!clientId.equals(remote.clientId()) || remote.enabled() || !keycloak.isAudienceCompliant(clientId))'),
('|| confirmedLink.enabled())','|| confirmedLink.enabled() || machineIdentities.isEmergencyRevoked(clientId)\n                || !keycloak.isAudienceCompliant(clientId))')])
edit(C+'internal/partner-m2m-provisioning-administration-api-v1.yaml','b30f4775e1fee0ddb8ae23b88a37f5ea91b7cbfa',[
('version: 1.0.0','version: 1.1.0'),('description: Both resources confirmed disabled','description: Both resources confirmed disabled and dedicated SIXPAY audience mapper verified'),
('        enables Keycloak or Payment. A 503 may indicate an uncertain outcome;','        enables Keycloak or Payment. A dedicated environment-configured access-token\n        audience mapper and empty scope lists are required. Existing divergent\n        clients are not repaired automatically. A 503 may indicate an uncertain outcome;')])
edit(C+'internal/partner-m2m-lifecycle-administration-api-v1.yaml','f226587ab2e254773f7c8f7e990fdbf09315c41f',[
('version: 1.0.0','version: 1.1.0'),('        resources. Unknown or divergent states','        resources or repairs audience mappers. Dedicated audience conformity is required.\n        Unknown or divergent states'),('        UNKNOWN and interrupted operations','        Dedicated audience conformity is required before enablement and confirmation.\n        Activation must not repair mappers or assign Payment scopes.\n        UNKNOWN and interrupted operations')])
edit(C+'external/keycloak-m2m-client-administration-integration-v1.md','5b996d835ff15a7a4334413631d35e3cf9d6067d',[
('Provider response 201 does not prove effective scope isolation. Verify realm defaults/mappers.','Provider response 201 does not prove effective scope isolation. Verify realm defaults/mappers.\n\n## PROV-4C.7B — approved local audience foundation\n\n- Create a disabled client with its dedicated `sixpay-api-audience` mapper in the client representation.\n- GET `/admin/realms/{realm}/clients/{uuid}/protocol-mappers/models` verifies the mapper.\n- Mapper: `oidc-audience-mapper`, configured custom audience, access token true, ID token false.\n- No mapper repair, deletion, global scope change or automatic migration of historical clients.\n- No blind retry. Effective role isolation and concurrency require independent validation.\n- Local only; no production authorization.')])
edit(C+'CONTRACT_REGISTRY.yaml','68c852bf90a7d109cfd2c4e7c5952892c33d8e33',[
('        - "Existing PROV-3A orchestration remains the only implementation of business workflow"','        - "Existing PROV-3A orchestration remains the only implementation of business workflow"\n        - "Dedicated environment-configured SIXPAY audience mapper required; no historical migration"'),
('        - "PROV-4B adds audited Security activation and durable Administration operation state"','        - "PROV-4B adds audited Security activation and durable Administration operation state"\n        - "Audience conformity required before activation and recovery; no mapper repair"'),
('        - "manage-clients privileges and inherited scopes require formal Security approval"','        - "manage-clients privileges and inherited scopes require formal Security approval"\n        - "Dedicated client audience mapper creation and read-back only; no realm-wide mutation"')])
# Existing test doubles must explicitly provide evidence; never default to success.
for name,sha,anchor,stub in [
('PartnerM2mProvisioningServiceTest','85c1d1eaed6f0786c98efa85389b61f8fd3dc53e','        when(partners.isActivePartner("PARTNER-1")).thenReturn(true);','        when(keycloak.isAudienceCompliant("machine-1")).thenReturn(true);'),
('PartnerM2mProvisioningRecoveryTest','13c7310d002bc33743289fc58f22676cab69db78','        when(partners.isActivePartner("PARTNER-1")).thenReturn(true);','        when(keycloak.isAudienceCompliant("machine-1")).thenReturn(true);'),
('PartnerM2mActivationServiceTest','7f096a4f78fe855fa8db3fd3f2cacee599e88a14','        when(partners.isActivePartner("PARTNER-1")).thenReturn(true);','        when(keycloak.isAudienceCompliant("machine-1")).thenReturn(true);'),
('PartnerM2mActivationConcurrencyTest','207239f9b2b0404bba9564d79302950756a34764','        when(partners.isActivePartner("PARTNER-1")).thenReturn(true);','        when(keycloak.isAudienceCompliant("machine-1")).thenReturn(true);'),
('PartnerM2mRecoveryAssessmentServiceTest','ed3dbd3a0647e5027adb4adfca61185107e20019','        when(partners.isActivePartner(PARTNER)).thenReturn(true);','        when(keycloak.isAudienceCompliant(CLIENT)).thenReturn(true);'),
('PartnerM2mRecoveryCompletionServiceTest','8647450911ddc2ece89b4b51ec9330c57b87599f','        when(kc.isOwnedEnabledAndScopeRestricted(CLIENT)).thenReturn(true);','        when(kc.isAudienceCompliant(CLIENT)).thenReturn(true);')]:
    edit(T+'application/service/'+name+'.java',sha,[(anchor,anchor+'\n'+stub)])
edit('backend/bootstrap/src/test/java/com/sixpay/bootstrap/integration/persistence/PartnerM2mActivationPostgreSqlIT.java','59dfd0e2aa97f93d0b68697ecfef1b80acd3dd9f',[
('        when(keycloak.enable(subject)).thenThrow(','        when(keycloak.isAudienceCompliant(subject)).thenReturn(true);\n        when(keycloak.enable(subject)).thenThrow(')])

# HTTP test fixture: return strict configuration and a dedicated mapper.
mapper_json = r'[{\"name\":\"sixpay-api-audience\",\"protocol\":\"openid-connect\",\"protocolMapper\":\"oidc-audience-mapper\",\"config\":{\"included.custom.audience\":\"sixpay-api\",\"access.token.claim\":\"true\",\"id.token.claim\":\"false\"}}]'
flags = r'\"protocol\":\"openid-connect\",\"publicClient\":false,\"serviceAccountsEnabled\":true,\"standardFlowEnabled\":false,\"implicitFlowEnabled\":false,\"directAccessGrantsEnabled\":false,\"authorizationServicesEnabled\":false,'
edit(T+'infrastructure/keycloak/KeycloakM2mClientAdministrationHttpTest.java','e69720c8eb0c81936062072fd4b8244dfd1d623e',[
('    private volatile String postedBody;', '    private volatile String postedBody;\n    private volatile boolean mapperPresent = true;'),
('        if ("GET".equals(method)) {','        if ("GET".equals(method) && path.endsWith("/protocol-mappers/models")) {\n            reply(e, 200, mapperPresent ? "'+mapper_json+'" : "[]");\n        } else if ("GET".equals(method)) {'),
(r' + "\",\"enabled\":" + enabled + ",\"attributes\":{\""',r' + "\",\"enabled\":" + enabled + ",'+flags+r'\"fullScopeAllowed\":false,\"defaultClientScopes\":[],\"optionalClientScopes\":[],\"attributes\":{\""'),
('    @Test void existingManagedDisabledIsReused() {','    @Test void missingMapperOnExistingClientIsRejectedWithoutWrite() {\n        exists = true;\n        mapperPresent = false;\n        assertEquals(KeycloakM2mAdminException.Category.CONFLICT, category(() -> adapter.createDisabled(CLIENT)));\n        assertEquals(0, posts.get());\n    }\n\n    @Test void existingManagedDisabledIsReused() {')])
edit(T+'infrastructure/keycloak/KeycloakM2mActivationHttpTest.java','3df1adf5d6bde0f888495822b3fde747f2211b29',[
('    volatile boolean fullScope = false;','    volatile boolean fullScope = false;\n    volatile boolean mapperPresent = true;'),
('        if ("GET".equals(e.getRequestMethod())) {','        if ("GET".equals(e.getRequestMethod()) && uri.endsWith("/protocol-mappers/models")) {\n            reply(e, 200, mapperPresent ? "'+mapper_json+'" : "[]");\n        } else if ("GET".equals(e.getRequestMethod())) {'),
(r' + "\"defaultClientScopes\":[],\"optionalClientScopes\":[],"',r' + "'+flags+r'\"defaultClientScopes\":[],\"optionalClientScopes\":[],"'),
('    @Test void unmanagedClientCannotBeEnabled() {','    @Test void missingAudienceCannotBeEnabled() {\n        mapperPresent = false;\n        assertEquals(KeycloakM2mAdminException.Category.CONFLICT, failureCategory());\n        assertEquals(0, puts.get());\n    }\n    @Test void unmanagedClientCannotBeEnabled() {')])

def plan(root):
    result=[]
    for rel,(expected,pairs) in PATCHES.items():
        p=root/rel
        if p.is_symlink() or not p.is_file() or not p.resolve().is_relative_to(root):
            raise ValueError(f'Missing or unsafe path: {rel}')
        raw=p.read_bytes(); normalized=raw.replace(b'\r\n',b'\n')
        if blob(normalized)!=expected:
            raise ValueError(f'Source differs from reference (no writes): {rel}')
        s=normalized.decode('utf-8'); old=s
        for before,after in pairs:
            if s.count(before)!=1:
                raise ValueError(f'Anchor not unique: {rel}: {before[:100]!r}')
            s=s.replace(before,after,1)
        if rel.endswith('/KeycloakM2mClientAdministrationAdapter.java'):
            start=s.index('    @Override public KeycloakM2mClientView createDisabled(')
            end=s.index('    @Override public KeycloakM2mClientView disable(',start)
            region=s[start:end]
            if region.count('return view(reloaded);')!=3:
                raise ValueError('Unexpected reconciliation branches')
            s=s[:start]+region.replace('return view(reloaded);','return confirmedDisabled(reloaded, token);')+s[end:]
        new=s.encode('utf-8')
        if b'\r\n' in raw: new=new.replace(b'\n',b'\r\n')
        result.append((rel,p,raw,new,old,s))
    return result

def write_atomic(p,data):
    fd,name=tempfile.mkstemp(prefix='.prov4c7b2-',suffix='.tmp',dir=p.parent)
    try:
        with os.fdopen(fd,'wb') as f: f.write(data)
        os.chmod(name,p.stat().st_mode & 0o777)
        os.replace(name,p)
    finally:
        if os.path.exists(name): os.unlink(name)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repo',type=Path,default=Path.cwd())
    mode=parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--dry-run',action='store_true')
    mode.add_argument('--apply',action='store_true')
    args=parser.parse_args(); root=args.repo.resolve()
    try:
        changes=plan(root)
        print('Reference: 0af1d8bab2049e732cb9d18fd895d36a17ea0caf')
        print('PARTIAL FOUNDATION ONLY — D12, effective roles and real Keycloak validation remain open.')
        for rel,p,raw,new,old,s in changes:
            print('MODIFY',rel)
            if args.dry_run:
                print(''.join(difflib.unified_diff(old.splitlines(True),s.splitlines(True),fromfile='a/'+rel,tofile='b/'+rel)),end='')
        if args.dry_run:
            print('\nDry run: no files written.'); return 0
        backup=root/'.sixpay-local-backups'/('prov4c7b2-'+datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%S%fZ'))
        if not backup.resolve().is_relative_to(root): raise ValueError('Unsafe backup directory')
        for rel,p,raw,new,old,s in changes:
            if p.read_bytes()!=raw: raise ValueError(f'Concurrent local edit: {rel}')
        for rel,p,raw,new,old,s in changes:
            target=backup/rel; target.parent.mkdir(parents=True,exist_ok=True); target.write_bytes(raw)
        done=[]
        try:
            for rel,p,raw,new,old,s in changes:
                if p.read_bytes()!=raw: raise ValueError(f'Concurrent local edit: {rel}')
                write_atomic(p,new); done.append((p,raw,new))
        except Exception:
            for p,raw,new in reversed(done):
                if p.read_bytes()==new: write_atomic(p,raw)
            raise
        print(f'Applied {len(changes)} files. Backups: {backup}')
        print('No gates executed. Do not deploy or mutate the existing laboratory.')
        return 0
    except (OSError,ValueError) as e:
        print('STOP:',e); return 2

if __name__=='__main__':
    raise SystemExit(main())
