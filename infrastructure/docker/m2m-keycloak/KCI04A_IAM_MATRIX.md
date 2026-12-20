# KCI-04A — Matrice de conformité IAM

Référence d'audit : `cfcb54bf19e8623f68c7546613d27528ce3250dc`.
Branche observée identique à cette référence lors de l'audit. Ce SHA est une
référence de traçabilité, non une branche permanente ou une politique de HEAD.
Contexte `INCOMPLETE_CONTEXT` : sources obligatoires récupérées, lecture exhaustive
non attestée (extraits ciblés des documents volumineux). Audit statique, aucun test
ni appel IAM exécuté. Ce document est un inventaire de travail pour KCI-04B–G,
non une politique de production ni une autorisation de mutation.

## Sources et autorité

Préfixe I = `infrastructure/docker/m2m-keycloak/`.
Préfixe A = `backend/administration/src/main/java/com/sixpay/administration/infrastructure/keycloak/`.
Préfixe S = `backend/security/src/main/java/com/sixpay/security/`.
Préfixe B = `backend/bootstrap/src/main/`.

| ID | Source |
|---|---|
| R | I/realm/sixpay-m2m-local-realm.json |
| K | I/scripts/bootstrap_keycloak.py |
| V | I/verify_admin_hardening.py |
| T | I/verify_token.py |
| H | I/ADMINISTRATION_IAM_RUNBOOK.md |
| L | I/BOOTSTRAP_KCI03.md |
| A1 | A/KeycloakM2mClientAdministrationAdapter.java |
| A2 | A/KeycloakM2mAdminConfiguration.java |
| S1 | S/infrastructure/authentication/machine/M2mJwtAuthenticationFilter.java |
| S2 | S/domain/authorization/M2mEntitlementScope.java |
| S3 | S/authorization/M2mEntitlementCatalog.java |
| B1 | B/resources/application-m2m-local.yml |
| B2 | B/resources/application-production.yml |
| B3 | B/java/com/sixpay/bootstrap/integration/partner/PartnerM2mProvisioningWiringConfiguration.java |
| E | documentation/architecture/security/m2m-entitlements.md |
| C | documentation/contracts/external/keycloak-m2m-client-administration-integration-v1.md |
| CR | documentation/contracts/CONTRACT_REGISTRY.yaml |
| P | documentation/runbooks/deploy_cloud_mvp/KEYCLOAK_PRODUCTION_PARAMETERS.md |

Le registre du contrat Keycloak indique ACTIVE_MVP / APPROVED / ACTIVE / true.
Le périmètre physique approuvé est local. C limite les mutations du backend;
les opérations IAM opérateur ne sont pas une extension du contrat backend.
Le runbook P contient des placeholders, pas une configuration validée.

## Matrice — realm et identité

Légende : LOCAL = valeur/qualification locale uniquement; BASE = invariant existant
à préserver; DECISION = approbation nécessaire; GAP = limite constatée;
LIVE = preuve dynamique encore nécessaire. BASE ne signifie pas GO production.

| Sujet | Observation | Classe | Source | Action / preuve |
|---|---|---|---|---|
| Realm métier | sixpay-m2m-local, enabled=true | LOCAL | R | Nom cible distinct à approuver (D01) |
| Display name | SIXPAY M2M - LOCAL TEST ONLY | LOCAL | R | Ne pas importer la fixture en production |
| TLS realm | sslRequired=none | LOCAL | R | Politique cible D02; ne pas recopier none |
| Inscription, login email, reset password | false, false, false | LOCAL | R | Valider politique cible D02 |
| Access token realm | accessTokenLifespan=300 s | LOCAL | R | D03: confirmer durée partenaire et admin |
| Algorithme, refresh, sessions, clocks | pas de politique explicite dans R | DECISION | R, S1 | D03/D04; relever valeurs effectives, test JWT réel |
| Version | 26.8.1 exigée par bootstrap | LOCAL | K, C | Version et compatibilité cible à qualifier |
| Identité humaine | master, rôle direct admin, distincte du client technique | BASE locale | K, L | Ne pas réutiliser le compte humain dans SIXPAY |
| Bootstrap initial | pas de création realm dans K | GAP | K | KCI-04B/F: création explicite après décision |
| Fixture | sixpay-partner-test enabled=true, secret externalisé | LOCAL | R | Jamais dans le realm cible sans fixtures |
| Clients partenaires | créés par Administration, marker sixpay.prov2.managed, disabled initialement | BASE | A1, C | Aucun client partenaire créé par le bootstrap realm |
| Révocation | barrières Security et coordination; aucune réactivation par installation | BASE | E, C | Préserver UUID, état disabled, secrets, liens et preuves |

## Matrice — client administratif et flows

| Sujet | Observation | Classe | Source | Action / preuve |
|---|---|---|---|---|
| Client ID | sixpay-m2m-admin | LOCAL | K, H, V | Conserver; D05 pour realm cible |
| Authentification | OIDC confidentiel, client-secret, serviceAccountsEnabled=true | LOCAL | K, H | Qualifier client_credentials et mauvais secret |
| Standard/implicit/direct grants | false | BASE locale | K, V | Conserver, preuves négatives |
| Authorization services | false à la création; absent/null ou false en lecture | BASE locale | K, C | Pas de settings d'autorisation |
| Token exchange, JWT grant, device, CIBA | quatre attributs false; absence traitée comme false par K | LOCAL/LIVE | K | Vérifier refus effectif; ne pas supposer absence = preuve |
| URI et origins | listes vides | BASE locale | K, V | Conserver |
| Full scope | false | BASE locale | K, V | Conserver |
| Associations default/optional | aucune, offline_access interdit | BASE locale | K, V, H | Vérifier associations et refus token |
| Rôles | manage-clients, query-clients, view-clients | LOCAL | K, H, C | D05: portée realm-wide et héritage à approuver |
| Scope mappings | trois rôles directs/effectifs, aucun realm mapping de scope | LOCAL | K, V | Vérifier toutes les sources de privilège |
| Service account roles | K vérifie groupes client directs et composite realm-management; pas tous les realm roles effectifs | GAP/LIVE | K | Audit indépendant des rôles realm, composites, groupes; aucune suppression globale |
| Mapper admin | aucun dédié | LOCAL | K, V | Ne pas ajouter audience Payment |
| Activation | seulement si client créé durant exécution | BASE | K | Client existant désactivé = refus, jamais réparation automatique |
| Secret | lecture en mémoire, aucune rotation par bootstrap | BASE | K, H | Prouver secret antérieur encore accepté; adoption KCI-05 |
| Secret lifetime | 7 jours / overlap 1h observés historiquement dans le laboratoire, pas une règle | LOCAL | H | D06, KCI-07; ne pas automatiser rotation/Vault |
| Visibilité | self lookup 200, users 403, offline_access 400 | LIVE local | V | Pas une preuve de visibilité de population ni isolation inter-realm |

## Matrice — catalogue, audience et JWT

| Scope exact | Route existante côté filtre S1 |
|---|---|
| payment.initiate | POST /api/v1/payments/initiate |
| payment.read | GET /api/v1/payments/{paymentReference} |
| payment.confirmation.read | GET /api/v1/payments/{paymentReference}/confirmation-challenge |
| payment.confirmation.verify | POST /api/v1/payments/{paymentReference}/confirmation-challenge/verify |
| payment.confirmation.resend | POST /api/v1/payments/{paymentReference}/confirmation-challenge/resend |

Ces cinq noms correspondent à R et S2; catalogue fermé, sensible à la casse.
A1 exige des identifiants uniques, OIDC, include.in.token.scope="true", aucun
mapper additionnel déclaré dans la représentation des scopes; C impose aussi
une revue indépendante des role mappings et mappers. L'absence d'un champ dans
une représentation ne suffit pas à prouver l'absence de privilèges effectifs.

| Sujet | Observation | Classe | Source | Action / preuve |
|---|---|---|---|---|
| Catalogue | cinq scopes précréés, display.on.consent.screen=false dans R | BASE locale | R,S2,A1,C | Créer uniquement catalogue approuvé; vérifier IDs, protocoles, mappers et rôles |
| Association | nouveaux clients sans scopes, projection optionnelle exacte | BASE | A1,E,C | Ne pas rendre Payment global/default; pas de grant par bootstrap |
| Audience | sixpay-api par défaut local; configurable backend | BASE locale | B1,A2,B3 | D07: valeur cible et correspondance Administration/Security |
| Mapper partenaire géré | sixpay-api-audience, oidc-audience-mapper, custom audience, access=true, id=false | BASE | A1,C | Créé par adapter, pas un mapper global |
| HF1 | introspection.token.claim=true, userinfo.token.claim=false, lightweight.claim=false tolérés si présents; autres clés refusées | BASE | A1,C | Conserver contrat de représentation |
| Mapper fixture | local-test-self-audience + local-sixpay-api-audience | LOCAL | R | Ne pas copier dans les clients gérés |
| JWT | signature via JWK, issuer et temps, aud contient valeur, scope exact, azp stable | BASE | S1 | aud contient != aud unique; preuve de claims réels et mauvais aud/iss |
| Strict | port autoritatif obligatoire en mode strict; erreur/refus = 403 | BASE | S1,E | Pas de fallback; activation runtime distincte de KCI-04 |
| Liaison | Security identité active/non révoquée, Partner actif, politique confirmée | BASE | E | Ne pas contourner droits persistés; test KCI-05 |
| mTLS | contrôle contractuel séparé | BASE | S1,B2 | KCI-06, aucun changement ici |
| Vérificateur partenaire | introspection active, client_id, scopes demandés inclus, audience présente, mauvais secret optionnel | LOCAL/GAP | T | Ne prouve ni signature backend, ni absence de scopes/audiences supplémentaires, ni TTL, ni azp, ni isolation |
| Transport vérificateur | T utilise ProxyHandler sans NoRedirect explicite, V refuse redirections; V CLI sans CA explicite, K fournit transport TLS | GAP | T,V,K | KCI-04F: réutiliser transport sûr; tests redirection et CA |

## Matrice — configuration Spring

| Propriété | Observation | Source |
|---|---|---|
| sixpay.administration.keycloak.enabled | condition explicite true | A2 |
| .base-url, .realm, .admin-client-id, .admin-client-secret | externalisés, défaut vide | A2 |
| .audience | SIXPAY_M2M_AUDIENCE:sixpay-api | A2 |
| sixpay.security.m2m.enabled | true local, false production | B1,B2 |
| sixpay.security.m2m.strict-entitlements-enabled | false dans overlay local; ne pas déduire politique production de cette valeur | B1,S1 |
| sixpay.administration.m2m-entitlements.enabled | false dans overlay local | B1 |
| sixpay.security.m2m.issuer-uri / jwk-set-uri | 8180 local historique; vides production, externalisés | B1,B2 |
| sixpay.security.m2m.audience | sixpay-api local; vide production, externalisée | B1,B2 |
| Cohérence audience | B3 refuse audience Administration vide ou différente de Security | B3 |

Le port 8180 est une valeur de laboratoire existante, pas un défaut à corriger
arbitrairement. Aucun changement Java ou flag nécessaire pour le présent audit.

## Décisions du propriétaire et paramètres restant à qualifier

| ID | Décision | Recommandation à valider |
|---|---|---|
| D01 | Nom realm cible | APPROUVÉ: sixpay-m2m, distinct de sixpay-m2m-local; aucun renommage automatique |
| D02 | Politique realm, transport et flows | Orientation approuvée: realm M2M sans fixture, pas de sslRequired=none en cible HTTPS, pas d’inscription publique; paramètres précis à qualifier, master hors périmètre |
| D03 | TTL tokens | Recommandation maintenue après question du propriétaire: 300 s partenaire, 60 s admin; confirmation de la durée cible et qualification de latence/expiration requises; aucune mutation runtime |
| D04 | Signature, refresh, sessions | Orientation approuvée; algorithme compatible, sessions et tolérance horloge à qualifier; aucun offline access administratif; absence de refresh token M2M recommandée |
| D05 | Privilèges admin | Orientation approuvée: trois rôles locaux, pas de realm-admin; qualification effective, héritage et isolation encore obligatoires avant production |
| D06 | Secrets | APPROUVÉ le 2026-12-12: dossiers restreints hors Git, injection runtime, rotation/révocation manuelles; Vault reporté; contrat C et registre CR alignés; ACL et exploitation à qualifier KCI-07 |
| D07 | Audience et catalogue | APPROUVÉ: sixpay-api et cinq scopes, aucune attribution globale |
| D08 | Divergence | APPROUVÉ: create absent / verify present / refuse drift; aucune réactivation, rotation, suppression ou réconciliation implicite |

Les orientations D01–D08 ont reçu l’accord de principe du propriétaire le
2026-12-12, avec une question sur D03. Aucun TTL, rôle ou paramètre runtime n’est
modifié ici. Recommandation D03: réutiliser le token partenaire en mémoire par
contexte d’habilitation, renouveler avant expiration (marge indicative 30 s),
éviter les acquisitions concurrentes. Mesurer les acquisitions et la latence
administrative avant toute optimisation KCI-05. Les durées proposées ne sont
pas une preuve de capacité. Les valeurs de signature/session non définies et
les preuves de sécurité restent à établir. Aucun GO production.

## Suite ciblée et critères

| Sous-lot | Écart / fichiers candidats (non créés) | Critère |
|---|---|---|
| B | Realm de référence sans fixture; nouveau fichier policy et bootstrap opérateur | Création sur lab HTTPS après décisions, aucun écrasement realm existant |
| C | Catalogue scopes et vérification indépendante; bootstrap realm | 5 noms uniques, IDs stables, aucune association Payment globale ou mapper parasite |
| D | K et V hardcodés sur realm local | Paramétrage explicite autorisé, même garde de client existant, mêmes secrets |
| E | TTL/flows/signature non consolidés | Politique approuvée et tests tokens réels; refus valeurs non conformes |
| F | T/V/K ne couvrent pas conformité complète | dry-run/verify sans mutation; TLS/no redirect; échecs ambigus sans retry; audit non secret |
| G | Preuve dynamique à réaliser | création neuve, seconde application sans mutation, UUID/secrets conservés, client révoqué préservé, persistance H2/PG/HTTPS |

L’audit initial KCI-04A n’a modifié aucun contrat. La consolidation D06 modifie
uniquement le contrat fournisseur et son registre, ainsi que cette matrice.
Aucune modification de realm, client, rôle, feature flag, code Java,
Compose, migration ou secret dans KCI-04A. Aucun test nouveau runtime nécessaire
pour une matrice documentaire. Les tests existants à préserver incluent
I/tests/test_bootstrap_keycloak.py, test_admin_hardening.py,
test_m2m1_configuration.py et test_persistent_configuration.py;
KeycloakM2mClientAdministrationHttpTest, KeycloakM2mEntitlementProjectionHttpTest,
M2mJwtAuthenticationFilterTest, M2mJwtStrictEntitlementFilterTest,
M2mStrictRuntimeConfigurationTest. Les résultats Java et LIVE KCI-04 sont NOT_RUN.
Le test Spring strict emploie notamment un JwtDecoder mocké: ce n'est pas une
preuve cryptographique ni une preuve PostgreSQL/Keycloak réelle.

Validation locale documentaire: appliquer le script externe en dry-run, apply,
puis apply (0 créations); relire cette matrice, exécuter les tests statiques
existants et les gates documentaires/hygiène/diff. Ne pas exécuter de mutation
IAM pour KCI-04A. Les preuves intégrées relèvent de KCI-04G/KCI-05. Les sources
volumineuses et les branches de code non examinées exhaustivement doivent être
complétées avant approbation finale de la politique. Aucun GO production.
