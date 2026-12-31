# M2M — politique d'habilitation autoritative (PROV-4C.7C.1)

Référence : 4b99aa4bdbcaa5325296e6b74ef0f9e77674f584. Orientations C-DEC-01 à 07 approuvées par le propriétaire dans la conversation. Spécification physique locale, aucune capacité runtime livrée par C.1. Production interdite. Les dépendances de sécurité et de concurrence ci-dessous sont des préconditions à l'ouverture de l'API, pas des preuves de leur réalisation.

## 1. Catalogue fermé et ownership

| Scope | Méthode et route existantes |
|---|---|
| payment.read | GET /api/v1/payments/{paymentReference} |
| payment.initiate | POST /api/v1/payments/initiate |
| payment.confirmation.read | GET /api/v1/payments/{paymentReference}/confirmation-challenge |
| payment.confirmation.verify | POST /api/v1/payments/{paymentReference}/confirmation-challenge/verify |
| payment.confirmation.resend | POST /api/v1/payments/{paymentReference}/confirmation-challenge/resend |

Comparaison exacte, sensible à la casse, aucun wildcard, aucun droit implicite. Security est propriétaire des droits. Administration orchestre via ports publics, Keycloak projette, Partner fournit l'éligibilité, Payment conserve le contrôle du client initiateur exact et du partenaire. Bootstrap compose. Aucun nouveau rôle, aucune API de secrets. Le contrat consultation existant est approuvé pour ce périmètre local par C-DEC-06, sans modification de route ni de payload.

## 2. Modèle physique retenu pour C.2 (pas de migration dans C.1)

Migration additive candidate V704__security_m2m_entitlements.sql. Ne jamais réécrire V700–V703. Toutes les tables appartiennent à Security. Les noms de colonnes ci-dessous matérialisent C-DEC-02; la DDL finale sera vérifiée contre les conventions du module et les contraintes de concurrence avant application.

| Table | Colonnes et contraintes |
|---|---|
| security_m2m_entitlement_policies | machine_identity_id UUID PK/FK vers security_partner_machine_identities.id; version BIGINT NOT NULL >= 0; projection_status VARCHAR(16) NOT NULL parmi CONFIRMED/PENDING/UNKNOWN/DRIFT; updated_at TIMESTAMPTZ NOT NULL |
| security_m2m_entitlement_scopes | machine_identity_id UUID FK vers policy; scope VARCHAR(64) NOT NULL (catalogue fermé); scope_kind VARCHAR(16) NOT NULL parmi DESIRED/EFFECTIVE; PK (machine_identity_id, scope_kind, scope) |
| security_m2m_entitlement_operations | machine_identity_id UUID FK vers policy; correlation_id VARCHAR(150); PK (machine_identity_id, correlation_id); expected_version BIGINT >=0; target_version BIGINT = expected_version+1; partner_identifier VARCHAR(64); actor_subject VARCHAR(150); reason VARCHAR(500); canonical_request TEXT; projection_status VARCHAR(16) mêmes valeurs; created_at/updated_at TIMESTAMPTZ; résultat confirmé immuable |

Absence de politique = version 0, ensembles vides, aucune habilitation effective. GET peut représenter cet état sans créer de ligne; CONFIRMED pour l'état logique initial n'est pas une attestation distante. Pas de backfill de droits. Création paresseuse sous verrou de l'identité; FK intra-module uniquement, pas de suppression en cascade des preuves. Verrou pessimiste sur identité existante, puis politique; version CAS et unicité de corrélation. Une opération non confirmée bloque les suivantes jusqu'à résolution autoritative; index unique partiel par identité pour PENDING/UNKNOWN/DRIFT. Journal sans secrets, tokens, cookies. Audit append-only existant : prévoir événements d'attribution/retrait et résultat, avec acteur, sujet, partenaire, corrélation, motif, avant/après (catalogue borné), version et date; adapter les contraintes SQL et l'enum ensemble en C.2. Ne jamais journaliser un payload fournisseur brut. Rétention de production à décider.

## 3. Protocole de remplacement

1. Autoriser uniquement une session humaine ADMIN, mutation protégée CSRF. Vérifier client géré, partenaire actif, identité non révoquée, ownership et version. Rejeter doublons, scopes inconnus, texte de contrôle, motif vide; ne pas accepter de secret dans le motif. L'accès GET ne déclenche aucune mutation distante.
2. Sous verrou et dans une transaction locale, réserver une commande durable. Même corrélation + même contenu canonique (partenaire, scopes triés, version attendue, motif) = replay sans mutation; contenu différent = 409. Vérifier le replay avant le contrôle de version. Une commande confirmée rejouée renvoie son résultat immuable, pas un nouveau grant; une commande non confirmée rejouée renvoie 503. L'état courant se consulte par GET.
3. Version suivante, désiré = cible, effectif = ancien effectif intersecté avec cible. Retirer immédiatement tout droit supprimé, enregistrer PENDING et audit atomiquement. Aucun nouveau droit effectif avant preuve distante. Pas de transaction SQL pendant I/O réseau.
4. Administration lit la projection, vérifie l'identité/ownership et l'audience HF1, retire les associations optionnelles non désirées, ajoute uniquement les associations approuvées absentes, relit exactement l'ensemble et ses invariants. Aucun changement de scope global, rôle, mapper ou secret. Aucune écriture sur un client non géré. Un écart préexistant non explicable est DRIFT; ne pas réparer silencieusement.
5. Après preuve exacte et revalidation de l'identité, du partenaire, de la réservation et de la version, commit effectif = désiré, CONFIRMED, audit et résultat immuable. HTTP 200 uniquement après commit confirmé. En cas de refus réseau ou résultat incertain : UNKNOWN, ou DRIFT si divergence confirmée; ne pas ajouter de droit effectif. 503, pas de retry aveugle ni compensation qui réintroduit des droits. Maintenir la barrière locale; procédure de récupération à formaliser en D. Si l'enregistrement d'incertitude échoue, PENDING reste une barrière durable.

## 4. Contrôle runtime

Sur chaque requête Payment M2M : signature, issuer, dates, audience, azp non vide, scope JWT exact, puis Security vérifie identité active, non révoquée, partenaire actif et droit effectif persistant. Si politique absente, droit absent, état indéterminé ou lecture indisponible : refus (pas de fallback JWT-only). Pendant PENDING/UNKNOWN/DRIFT, refuser tout accès métier de l'identité (choix conservateur de mise en oeuvre; l'intersection persistée conserve la borne maximale). Une requête commencée avant le retrait n'est pas rétroactivement annulée; la prochaine décision après commit refuse le droit retiré. Ownership Payment reste inchangé; 404 pour paiement absent/non visible. JWT invalide 401; permission insuffisante 403. Réattribution : la preuve de fraîcheur d'un JWT ancien reste à spécifier avant autorisation de ce scénario; ne pas prétendre qu'un simple scope réattribué impose un nouveau JWT. Aucun cache d'autorisations non invalidé.

## 5. Cycle de vie et concurrence (préconditions bloquantes)

C.2 peut livrer la persistance et le garde strict sans API de grant exposée; C.3 ne doit exposer aucune mutation tant que les conditions suivantes ne sont pas démontrées : sérialisation durable inter-opérations pour un client (provisionnement, activation, grant/retrait, rotation, révocation), réservation persistée avant mutation distante, révocation prioritaire et irréversible, revalidation avant tout commit de grant, récupération d'un état incertain sans replay. D12 traite aussi la fenêtre création Keycloak/association Security. Le mécanisme physique partagé et ses modifications de schéma restent à préciser dans D; ne pas inventer une table de coordination dans C.1. Ne pas remplacer les contrôles scopes vides B par des contrôles permissifs : les futurs changements activation/recovery/rotation doivent comparer aux droits autoritatifs et conserver les invariants B/HF1. Pas de migration automatique des clients historiques. ADMIN unique en laboratoire; séparation des tâches et rétention à décider avant production. Aucun changement de flag existant; profil strict et feature flag d'exposition à définir et inscrire au registre avant C.2/C.3.

## 6. Validation et traçabilité

C01 zéro droit par défaut / 403; C02 ADMIN, CSRF, refus M2M et non ADMIN; C03 scope inconnu/doublon/ownership/révocation; C04 projection exacte et replay; C05 concurrence/version/timeout et 503; C06 même JWT refusé après retrait; C07 JWT signé avec scope non approuvé refusé; C08 payment.read 200 seulement avec paiement réel du client initiateur, autres machines 404; C09 atomicité audit et absence de secrets; C10 conservation de B/HF1, activation/rotation/recovery sans contournement; C11 régression LOCAL/LDAP/OIDC et Payment. C.1 ne réalise aucun de ces tests runtime.

Sources : registre des contrats, M2mJwtAuthenticationFilter, PartnerMachineIdentityMutationService, SecurityAuditEventType, migrations V700–V703, PaymentConfirmationPartnerAccessGuard, KeycloakM2mClientAdministrationPort et contrat fournisseur; dossier C-DEC approuvé. C.2/C.3 nécessitent une revue des points de construction du filtre et de la configuration réelle des chaînes de sécurité. Aucune autorisation production.

## 7. Fondation Security — livraison C.2, validation locale requise

La migration additive V704 matérialise les trois tables; aucun backfill de droits, aucune migration V700–V703 réécrite. Les mutations JPA utilisent le verrou existant de l'identité, puis le verrou de politique, le CAS version/état et les contraintes d'unicité. Chaque transaction de réservation ou de résultat est autonome (REQUIRES_NEW); aucun I/O fournisseur. Le résultat confirmé est reconstruit à partir de la commande canonique immuable, y compris après une version ultérieure. Les événements append-only M2M_ENTITLEMENT_REPLACE_RESERVED, M2M_ENTITLEMENT_REMOVED, M2M_ENTITLEMENT_GRANTED et M2M_ENTITLEMENT_PROJECTION_RESULT sont atomiques avec la mutation. Le détail borné contient version, effectif avant/après et désiré; le motif intégral est conservé dans le journal corrélé, pas dupliqué dans le champ audit de 500 caractères. Aucun secret ne doit être transmis comme motif.

Le port M2mEntitlementAuthorizationUseCase lit en une requête le lien actif/non révoqué, la politique CONFIRMED et le scope désiré/effectif, puis consulte l'éligibilité Partner. Absence, état incertain ou erreur = refus, sans cache. Le constructeur strict de M2mJwtAuthenticationFilter accepte ce port obligatoire et est couvert par des tests ciblés. Le constructeur et les chaînes HTTP existantes ne sont pas remplacés: l'activation runtime reste bloquée jusqu'à formalisation/inscription du profil strict et des flags. Aucun contrôleur d'habilitation ni accès Keycloak n'est livré. Le port de gestion est interne et requiert ADMIN; la vérification session humaine/CSRF et la preuve distante relèvent de C.3, dont l'exposition reste bloquée par D12 et la coordination inter-opérations. Un appelant interne de confirm doit fournir exclusivement la preuve exacte de projection; le test de persistance simule cette preuve, pas une validation Keycloak.

Les tests unitaires et PostgreSQL/Testcontainers sont fournis pour validation locale. Aucun succès runtime, laboratoire ou CI n'est attesté par la présence de ces fichiers. Le comportement d'un JWT ancien après réattribution, les conditions de récupération UNKNOWN/DRIFT et la politique de rétention restent soumis aux décisions prévues en C.1/D.

## 8. Projection Administration — implémentation indépendante, non exposée

Le port KeycloakM2mEntitlementProjectionPort et le service PartnerM2mEntitlementProjectionService permettent de tester la projection optionnelle et l'orchestration sur les ports Security existants. Le service n'est ni bean Spring ni contrôleur : aucune mutation runtime n'est autorisée avant D12, la validation du garde strict, la preuve de visibilité des scopes et la revue IAM indépendante. Les contrôles historiques de scopes vides restent inchangés. Les lectures vérifient le catalogue des cinq scopes, les identifiants exacts, la configuration OIDC, les associations et le mapper dédié; aucun scope global, secret ou rôle n'est modifié. La visibilité réelle et les role mappings du catalogue doivent être attestés indépendamment dans le laboratoire avant tout usage réel. Un refus ou résultat incertain ne déclenche aucun retry ni compensation; une divergence observée est DRIFT. Les tests HTTP locaux simulent le fournisseur, ils ne constituent pas une preuve Keycloak réelle. Aucun flag ni contrat modifié.

## 9. Validation intégrée des composants

M2mEntitlementPersistenceIT assemble les services Security transactionnels, PostgreSQL/Flyway, l'orchestrateur Administration et le véritable adaptateur HTTP vers M2mEntitlementHttpFixture (boucle locale, fournisseur simulé). Le filtre strict utilise le vrai port d'autorisation; le décodeur JWT, l'acteur et l'éligibilité Partner sont simulés. Les nouveaux scénarios couvrent attribution, remplacement et retrait, replay immuable, conflit, isolation de politique, même jeton refusé après retrait, réponse 503 après application distante, dérive et révocation avant confirmation. Le statut 200 du filtre signifie uniquement que la chaîne témoin est atteinte; aucune consultation Payment réelle n'est attestée. Les tests C.2 existants couvrent concurrence et rollback audit. Aucun endpoint, bean runtime, flag, contrat ou migration n'est modifié. La preuve Keycloak réelle, CSRF, ownership Payment et coordination D12 restent à réaliser avant exposition. Aucun résultat d'exécution n'est déclaré ici.

## 10. Fondation de coordination durable D12

Décisions D-DEC-01 à 07 approuvées par le propriétaire. V808 appartient à Administration : une ligne client fixe le partenaire et porte une barrière de révocation permanente, une seconde table conserve les opérations et leur version CAS. La réservation et les transitions sont des transactions applicatives REQUIRES_NEW, avec verrou de ligne client avant écriture. L’index partiel interdit deux opérations ordinaires non terminées; la révocation possède une réservation distincte et bloque les nouveaux claims et les confirmations ordinaires. RESERVED, IN_FLIGHT, UNRESOLVED et COMPLETED sont des états internes, pas des statuts REST. Aucun déblocage automatique, aucun backfill, aucune donnée secrète. Le port est interne et suppose un appelant ayant vérifié l’ownership et les preuves métier. La fondation n’est pas câblée aux services runtime : D.3–D.5 doivent raccorder tous les writers, traiter les opérations historiques et appliquer le confinement Security immédiat, indépendamment du coordinateur. La barrière de coordination ne prouve ni révocation Security ni convergence Keycloak. Les transitions de récupération restent à implémenter en D.5. Aucun flag, contrat ou contrôle HF1 modifié. Tests PostgreSQL à exécuter localement.

## 11. Raccordement D12 : provisionnement, activation, habilitations et rotation

Le coordinateur V808 est construit dans Bootstrap, et les services de provisionnement, activation et rotation sont construits avec ce coordinateur et le port public de politique Security. Les constructeurs historiques subsistent pour les fixtures isolées; ils ne doivent pas être utilisés pour un nouveau câblage runtime. La variante coordonnée de la projection des habilitations reste non exposée jusqu'à D.6. Réservation et IN_FLIGHT sont commis avant les mutations; la rotation conserve IN_FLIGHT pendant OVERLAP_CONFIRMED et ne termine qu'après adoption, invalidation vérifiée et promotion Vault. Les erreurs après réservation conservent IN_FLIGHT/UNRESOLVED, sans reprise aveugle. Les journaux Administration historiques non terminés et toute révocation historique bloquent une nouvelle réservation ordinaire; aucune migration automatique. Le provisionnement reste à zéro scope; activation et rotation comparent exactement les scopes autoritatifs CONFIRMED, avec les contrôles HF1 et les associations du catalogue pour les ensembles non vides. Les mutations distantes n'ont aucune transaction SQL ambiante. La récupération et le raccordement de la révocation prioritaire restent D.5. Les réservations incertaines exigent une intervention contrôlée; un conflit après réservation peut nécessiter cette intervention même si aucun effet distant n'a été réalisé. Aucun résultat de test réel n'est attesté, aucune exposition supplémentaire ni activation production.

Les commandes à version obsolète sans résultat D12 confirmé sont refusées avant réservation. Les replays d’habilitations historiques sans réservation D12 ne sont pas automatiquement repris : revue opérateur nécessaire avant exposition. Les contrôles de projection exacte pour activation/rotation relisent aussi les associations de scopes; le cas zéro scope ne nécessite pas la présence des cinq scopes globaux. Les tests de service et HTTP utilisent des fournisseurs simulés, et les tests PostgreSQL vérifient les claims et les barrières historiques.

## 12. D12 — révocation et récupération (D.5, fondation partielle)

V809 ajoute RECOVERY_IN_FLIGHT aux seuls états internes du coordinateur. La récupération d’activation exige une attestation de quiescence, une réservation CAS, les preuves Security/audit et la projection exacte des habilitations. Aucune mutation Keycloak/Security par la récupération. Les échecs conservent la réservation. La révocation réserve la barrière D12 avant confinement Security et désactivation Keycloak. Une opération ordinaire non terminée interdit de déclarer la convergence distante; une requête déjà en vol peut encore aboutir. Aucun déblocage automatique. La réconciliation des révocations incertaines et des autres types d’opération, ainsi que les interruptions entre journaux spécialisés et D12, restent à traiter avant activation stricte. Aucun nouveau contrat HTTP ni changement de flag. Tests locaux requis.

## 13. Validation réelle des habilitations — préconditions et preuves

Révision de constat : `5d606b8487ee7fd9f379d3833e7effb8ee01ce4b`.
Les tests D.6 sont déclarés réussis par le propriétaire ; aucune nouvelle
preuve d’exécution n’est enregistrée dans cette section.

Le filtre construit par SixpaySecurityAutoConfiguration dispose maintenant
d'un raccordement strict opt-in à M2mEntitlementAuthorizationUseCase. La
projection coordonnée PartnerM2mEntitlementProjectionService reste non exposée.
L'ouverture de l'API d'habilitations reste conditionnée aux preuves du garde
runtime, de la coordination durable et de la revue IAM. Ne pas contourner par
un grant SQL, un changement manuel de scopes sur un client géré ou un JWT simulé.
Aucun contrat modifié. Les validations du raccordement restent NOT_RUN.

### Campagne locale à compléter après levée des préconditions

Utiliser un laboratoire isolé et des identités de test dédiées. Préserver le
client de rotation déjà validé. Ne pas réinitialiser un realm ou un volume
existant. Les secrets et jetons restent hors des preuves et des logs.

| Contrôle | Preuve attendue | État |
|---|---|---|
| IAM | Visibilité des cinq scopes, absence de role mappings et de mappers additionnels, refus inter-realm | NOT_RUN |
| Provisionnement | Client et association désactivés, aucun scope attribué | NOT_RUN |
| Activation | Client géré, partenaire actif, audience exacte, zéro droit implicite | NOT_RUN |
| JWT réel | Signature, issuer, audience, azp et scopes vérifiés par le backend réel | NOT_RUN |
| Habilitations | ADMIN + CSRF, remplacement exact, version et replay, aucun grant implicite | BLOCKED |
| Payment | 200 pour le paiement réel de la machine initiatrice, 404 pour une autre machine autorisée, 401 JWT invalide, 403 droit absent | BLOCKED |
| Retrait | Même JWT valide refusé après retrait confirmé, aucune réémission nécessaire | BLOCKED |
| Révocation | Confinement Security, ancien JWT refusé, désactivation distante vérifiée | NOT_RUN |
| Concurrence | Claims PostgreSQL, aucune mutation ordinaire concurrente, révocation prioritaire | NOT_RUN |
| Incertitude | Pas de succès ni retry aveugle, preuves durables et revue opérateur | NOT_RUN |
| Rotation | Laboratoire dédié seulement, overlap/adoption/invalidation, aucune fuite de secret | NOT_RUN |
| mTLS | Preuve de la frontière gateway si applicable ; aucune affirmation de déploiement | NOT_RUN |
| Régression | LOCAL, LDAP, OIDC, Payment, gates backend et baseline | NOT_RUN |

Les tests M2mEntitlementPersistenceIT avec fournisseur HTTP simulé et décodeur
mocké restent des preuves de composants, pas de la chaîne runtime réelle.
Une réponse 404 sans droit valide ne démontre pas l'ownership. Un test de
retrait doit d'abord établir un 200 sur le même paiement et le même JWT non expiré.
La réattribution et la fraîcheur des anciens JWT restent une décision ouverte.
Aucun GO production ; le MVP ne doit pas dépendre de Vault.

### Raccordement strict du garde runtime

Le mode `sixpay.security.m2m.strict-entitlements-enabled` est désactivé par
défaut. Dans le laboratoire isolé uniquement, ajouter le profil `m2m-local`
au profil sécurisé existant et définir `SIXPAY_M2M_STRICT_ENTITLEMENTS_ENABLED=true`
avec `SIXPAY_M2M_ENABLED=true`. Ne pas combiner avec production, preproduction,
dev ou standalone. Les configurations qui n'installent pas exactement un
filtre strict dans une chaîne unique sont rejetées au démarrage. Le mode strict
exige le port Security existant : aucune substitution JWT-only en cas de bean
manquant, ambigu ou indisponible. Le mode historique reste inchangé lorsque
le flag est false ; il ne constitue pas une validation du garde strict.

Le filtre conserve les vérifications de signature, issuer, audience, expiration,
scope exact et azp. Le service autoritatif lit à chaque requête l'association,
la révocation, la politique CONFIRMED et les scopes désiré/effectif, puis vérifie
l'éligibilité du partenaire. Aucune mise en cache ni mutation d'habilitation.
Les tests de composition Spring et les tests existants du filtre et de la
persistance doivent être exécutés localement. Ils ne remplacent pas la preuve
Keycloak réelle. Les clients sans politique confirmée sont refusés : ne pas
utiliser le mode strict pour le trafic existant sans préparer les habilitations
par le parcours approuvé. L'API d'administration relève du lot E.2.

### E.2 — Exposition locale conditionnelle

Le flag `sixpay.administration.m2m-entitlements.enabled` reste false par défaut.
Le contrôleur et le service coordonné exigent Keycloak administration, M2M et
le garde strict actifs, le profil m2m-local isolé et la maintenance désactivée.
GET et PUT exigent une session humaine ADMIN ; PUT conserve le contrôle CSRF,
y compris en présence d'un header Authorization (refusé par le contrôleur).
Aucun contrat ni migration modifié. Avant activation locale, effectuer la revue
IAM du catalogue et des privilèges. Aucun GO production. Tests E.2 NOT_RUN.

### E.3 — Campagne HTTP réelle (préparation, NOT_RUN)

Révision de référence : `1ccf48469805c7bf4be0159472069b41733684b6`.
Les gates E.1/E.2 sont déclarées réussies par le propriétaire. Aucun résultat
Keycloak réel E.3 n'est attesté. Le script `infrastructure/docker/m2m-keycloak/prov4c7e3_validate.py`
utilise uniquement les endpoints existants et des JWT réellement émis. Il ne
modifie ni configuration, ni schéma, ni données directement en SQL. Il ne
provisionne pas, ne déclenche aucun paiement et ne réinitialise aucun service.

Avant exécution : laboratoire isolé, données synthétiques, deux clients gérés
jetables distincts (hors client de rotation existant), deux paiements initiés
par les machines respectives via le parcours approuvé, politiques CONFIRMED
avec payment.read, sessions humaines ADMIN et non-ADMIN. Vérifier les flags
M2M, strict et entitlements ainsi que l'administration Keycloak et l'absence
de maintenance. Revue IAM indépendante obligatoire : visibilité effective des
cinq scopes précréés, absence de role mappings/mappers additionnels, isolation
inter-realm et privilèges minimaux. Ne pas attribuer de droits directement dans
Keycloak ou SQL ; utiliser le parcours approuvé. La création de paiements se
fait uniquement dans le bac bancaire de test, jamais en production.

L'outil accepte des origines loopback HTTP(S) sans redirection ni proxy et
saisit les secrets/cookies sans écho. Sans `--withdraw-read`, il exécute les
lectures et contrôles négatifs (PUT qui doivent être refusés), et retourne 2
pour une campagne partielle. Avec cette option et confirmation explicite,
il retire payment.read du premier client en conservant ses autres scopes,
prouve le 403 sur le même JWT encore valide après un 200, vérifie le replay
et le conflit de contenu. Aucune restauration automatique ni retry après
incertitude. En cas d'échec, arrêter et examiner les journaux autoritatifs.
Les preuves HTTP ne remplacent pas les lectures indépendantes Keycloak,
PostgreSQL et audit. Aucun secret, JWT, cookie ou corps de réponse à conserver.

| Preuve E.3 | Modalité | État |
|---|---|---|
| Catalogue IAM et isolation inter-realm | revue indépendante et lectures fournisseur | NOT_RUN |
| Provisionnement/activation zéro scope implicite | parcours réel approuvé | NOT_RUN |
| Attribution initiale et readback exact | PUT ADMIN, GET Security, lecture Keycloak | NOT_RUN |
| Session ADMIN, CSRF, ownership, version | outil HTTP et session non-ADMIN manuelle | NOT_RUN |
| JWT valide/invalide et ownership Payment | outil HTTP, deux paiements connus | NOT_RUN |
| JWT sans scope | token réel sans payment.read, GET 403 | NOT_RUN |
| Retrait même JWT et replay | outil HTTP, vérification indépendante absence de mutation replay | NOT_RUN |
| Concurrence et révocation prioritaire | laboratoire dédié et preuves PostgreSQL D12 | NOT_RUN |
| Incertitude fournisseur et arrêt sans retry | injection de panne contrôlée, laboratoire dédié | NOT_RUN |
| Rotation, audit, non-régression humaine | preuves existantes à compléter pour la campagne globale | NOT_RUN |

Les scénarios nécessitant mutation, panne, concurrence ou révocation ne doivent
jamais cibler le client déjà validé en rotation. Ne pas réattribuer payment.read
pour restaurer automatiquement le test : la fraîcheur des anciens JWT après
réattribution reste une décision ouverte. La récupération des interruptions
entre journaux et des opérations incertaines reste une limite connue. Aucun
GO production, aucune évolution de contrat ou de politique mTLS.

## PROV-4D — Administration Angular locale

La route `/administration/m2m` réutilise la session humaine, le guard ADMIN,
les clients Partner et les contrats M2M approuvés. L'accès UI est limité à
une origine loopback, au mode API même origine, hors production et standalone.
Ce contrôle frontend ne remplace jamais la sécurité backend. Les flags
backend existants restent inchangés et désactivés par défaut selon leur registre.

Les états Keycloak/Security affichés sont les dernières réponses confirmées,
non une lecture temps réel. La politique Security est consultable par clientId.
Le suivi des commandes est temporaire et ne constitue pas un journal durable.
Les incidents utilisent la feature existante. Aucun listing global M2M,
aucune rotation, aucun secret, aucun Vault, aucune récupération automatique.
Une commande non confirmée bloque les mutations dans la page; conserver la
corrélation et réconcilier côté opérateur avant de rouvrir le parcours.
Les tests HTTP unitaires et Playwright avec réponses simulées restent NOT_RUN;
la preuve de bout en bout avec backend réel et Keycloak est distincte.
Aucun GO production.

### PROV-4D.2 — Remplacement Angular des habilitations

Le même écran utilise le PUT approuvé après lecture de la politique CONFIRMED,
avec session ADMIN et CSRF Angular même origine. La sélection représente tout
le nouvel ensemble (vide autorisé), le motif est obligatoire, la version lue
et la corrélation sont transmises. Une version non représentable exactement
par JavaScript interdit l'édition. Un conflit impose une nouvelle lecture et
une décision explicite; aucun retry automatique. Une réponse incertaine bloque
les mutations de la page et requiert une réconciliation opérateur. Une nouvelle
page ne constitue pas une preuve de réconciliation. Aucun flag, contrat, secret,
rotation ou production modifié. Validations 4D.2 et preuve réelle : NOT_RUN.

## PROV-4D.3 — Campagne navigateur réelle, locale et explicite

Le script `frontend/scripts/prov4d3-real-m2m.mjs` utilise Chromium Playwright
avec le serveur Angular integration déjà démarré, le backend réel et Keycloak.
Il est hors des suites automatiques : aucune interception, aucun retry, aucun
changement de flags, aucune création de paiement automatique. L'opérateur
confirme le laboratoire, se connecte avec sa session ADMIN et choisit un
partenaire actif. Chaque campagne crée un nouveau client de test unique.
Le secret est lu sans écho après provisionnement, hors de SIXPAY, et conservé
uniquement en mémoire. Aucun trace, screenshot, stockage de session ou rapport
contenant des credentials. L'opérateur crée un paiement de laboratoire par
le parcours approuvé avec cette identité avant la vérification Payment.

Exécuter depuis `frontend` dans un terminal interactif (PowerShell conseillé) :
`node scripts/prov4d3-real-m2m.mjs withdraw`, puis avec un nouveau client
`node scripts/prov4d3-real-m2m.mjs revoke`. Les deux campagnes sont distinctes.
Le retrait de payment.read n'est jamais restauré automatiquement. En mode
withdraw, la révocation finale nettoie l'accès mais ne prouve pas séparément
le refus d'un JWT auparavant autorisé par révocation ; le mode revoke le fait.
Les preuves IAM indépendantes, PostgreSQL, ADMIN négatif, CSRF négatif,
concurrence et panne restent à documenter séparément. En cas d'échec, aucune
compensation ni nouvelle mutation automatique ; réconciliation opérateur.
Les campagnes et toutes les gates restent NOT_RUN. Aucun GO production.

## Emergency revocation reconciliation (approved local target)

The dedicated contract `documentation/contracts/internal/partner-m2m-revocation-reconciliation-administration-api-v1.yaml`
implements the approved REC-D01–D17 decisions. This section defines the target,
not deployed functionality or execution evidence. Runtime implementation,
transactional integration tests and security qualification are pending. Production
remains NO-GO. No Angular, new role, privilege, dependency or other business module
change is authorized.

### Ownership, prerequisites and state transitions

Administration owns the orchestration and both Administration journals; Security
owns identity and audit through reviewed public ports. Keycloak owns provider
state. Bootstrap composes only. No direct cross-module SQL/repository access.
Require exact client, partner, historical correlation and actor across the existing
records; the historical Security audit is `M2M_LINK_DISABLED` / `REVOKED` with
matching metadata and no contradictory subsequent evidence. Require the existing
identity disabled and emergency_revoked=true, the D12 REVOCATION reservation true,
no unfinished ordinary D12 operations or incompatible legacy activation/rotation
and Security entitlement operations. The target revocation itself is not an
ordinary blocker. Do not create missing journals or backfill historical records.

| Specialized journal | D12 before | D12 after | Condition |
|---|---|---|---|
| REMOTE_IN_FLIGHT | UNRESOLVED vN | RECOVERY_IN_FLIGHT vN+1 | Exclusive durable CAS, verified quiescence |
| REMOTE_IN_FLIGHT | RECOVERY_IN_FLIGHT vN | RECOVERY_IN_FLIGHT vN+1 | Explicit diagnosed interrupted recovery, renewed quiescence and fresh evidence |
| REMOTE_IN_FLIGHT to COMPLETED | RECOVERY_IN_FLIGHT vN | COMPLETED vN+1 | All evidence verified; both journals and audit commit atomically |

No other state pair is eligible; an already completed or inconsistent pair is
not reopened. A failed claim causes no provider or identity mutation. After a
successful claim, failure retains RECOVERY_IN_FLIGHT and permanent barriers.
No automatic expiry, blind retry or SQL repair. A lost HTTP response after commit
requires read-only diagnosis of both journals and the audit before any new action.

### Atomicity and durable evidence

TX1 validates ownership, correlation, exact expected status/version and local
invariants under the existing D12 client lock, claims recovery and commits. No
provider I/O inside that transaction. Obtain fresh provider evidence via the
Administration-owned read-only port between transactions. Independently verified
realm and visibility are required for ABSENT; DISABLED requires a uniquely
identified managed client with explicit boolean false and matching ownership.
Malformed, active, unmanaged, ambiguous, contradictory or unavailable evidence
fails closed. The existing Optional lookup alone is not sufficient.

TX2 revalidates the claim/version, both journals, permanent barriers, Security
identity and committed historical audit, and absence of conflicting operations.
Use a dedicated transaction boundary, not the existing independent REQUIRES_NEW
transition calls. Both Administration journal transitions and the new Security
audit must commit or roll back together through public Security interfaces and
the same transactional resource. No external I/O under the database lock.
Prove actual Spring/PostgreSQL transaction participation and rollback on failure
at each write before enabling the API. Preserve existing normal-operation
transaction boundaries.

Security records the dedicated append-only `M2M_REVOCATION_RECONCILED` event,
`provider=KEYCLOAK`, `outcome=ABSENT` or `DISABLED`, authenticated recovery actor,
client, partner, original correlation and time. The non-secret detail carries
realm, proof time, current visibility evidence reference and operation/version
context. Do not expose or persist secrets, credentials or raw provider payloads.
Preserve original historical actor, correlation and audit without rewriting.
REC-D12 authorizes a future additive Security Flyway migration extending the
existing audit type/target constraints; no new table or columns and no modification
of delivered migrations. No migration or Java is delivered with the contract.

### Maintenance and HTTP boundary

Reuse `sixpay.administration.m2m-recovery.maintenance-enabled` (false by default).
The flag is not a global quiescence guarantee. An isolated secured local runtime,
verified stopped prior workers, exclusion of competing M2M work and external IAM
mutations, and current independent visibility proof are operational prerequisites.
An attestation alone is insufficient. If these conditions cannot be established,
refuse completion. Do not extend the runtime admin account privileges.

The dedicated POST requires a genuine human SIXPAY ADMIN session and the existing
XSRF-TOKEN / X-XSRF-TOKEN convention. Bearer, synthetic standalone ADMIN and
insecure/stateless profiles are excluded. Reuse the existing secured filter chain;
no second chain or global CSRF relaxation. Verify actual filter configuration,
session provenance, maintenance activation and absence of bearer-CSRF bypass before
exposure. Maintenance false leaves the route unavailable. No production release.

### Qualification and traceability

| Decision | Required proof (not executed by contract delivery) |
|---|---|
| REC-D01, D02, D04, D10, D16 | Strict ABSENT/DISABLED evidence; deny insufficient visibility, malformed, active, unmanaged and ambiguous results; zero provider mutations |
| REC-D03, D07, D14 | Human ADMIN session, CSRF, bearer rejection, disabled flag and insecure profile rejection |
| REC-D05, D06, D15, D17 | D12 CAS, stale version, two recoverers, durable barrier, interrupted reclaim only after quiescence |
| REC-D08, D11, D12, D13 | Historical audit proof, distinct actor, append-only proof, transactional rollback between writes on real PostgreSQL |
| REC-D09 | No Angular changes |

Run targeted unit, HTTP, provider, PostgreSQL concurrency and rollback tests;
replay V3.02A/B and applicable integration/non-regression gates. Validate the
physical contract, registry, manifest and flag alignment first. Resolve real
incidents individually only after qualified implementation and fresh independent
read-only evidence. Do not infer a Payment JWT denial proof from reconciliation
alone. Disable maintenance after the operation. All new runtime proofs: NOT_RUN.


### Security revocation evidence foundation

Security provides `PartnerM2mRevocationAuditEvidenceQuery` and
`PartnerM2mRevocationReconciliationAuditUseCase` through its configuration.
The proof verifies the exact historical audit, disabled/revoked identity and
absence of unfinished Security entitlement operations. The audit writer
requires an existing writable transaction and repeats the proof under the
Security identity lock. It records the authenticated ADMIN actor and typed
provider evidence, never raw provider payloads. V705 extends the existing
append-only audit constraints without altering prior migrations or identity data.
The caller must independently establish genuine human session, maintenance,
quiescence, authoritative provider evidence and D12 ownership. The ports alone
are not an operational reconciliation capability. Cross-journal atomicity and
HTTP/runtime qualification remain pending; no production exposure.


### Strict read-only Keycloak revocation proof

Administration exposes an in-process `KeycloakM2mRevocationConfinementPort`.
The dedicated path shares the existing Keycloak settings and HTTP transport,
not the permissive legacy `findExact` result. The old provisioning, activation,
rotation and entitlement behavior remains unchanged. The proof checks a fresh
administrative token, exact self lookup, exact target lookup and, for DISABLED,
a direct UUID read confirming the same managed identity and explicit boolean
false. HTTP 200 and a well-formed, single JSON value are mandatory; unexpected
list entries, duplicate JSON fields, ambiguous UUIDs and all errors fail closed.
The target cannot be the configured administrative client. No client mutation,
additional provider endpoint, privilege, schema, feature flag or controller.

The separate `IndependentKeycloakVisibilityPort` is a trusted internal boundary,
not a request attestation or a source of proof by itself. It must resolve
independent current realm identity, effective population visibility, target
state and operational exclusion of concurrent IAM changes. The adapter binds
corroboration to origin, realm, administrative client, exact historical target,
operation/version and a fresh execution nonce. Corroboration must have been
observed during the same invocation, and the overall proof window is at most
one minute (conservative evidence freshness, not a D12 claim timeout). The
provider observation must agree. DISABLED additionally requires a matching
historical provider UUID established independently, never inferred from the
current client or marker alone. ABSENT has no current provider UUID.

No independently qualified runtime corroboration source is delivered by this
foundation: the existing HF1 verifier is a diagnostic, not such a source.
With zero or multiple candidate source beans the configured port refuses before
any network request. A concrete source must establish and retain independently
verified evidence tied to each execution; a generated UUID, boolean attestation,
old report or copied current UUID is not acceptable. No finalization or real
incident is authorized by this foundation. The source trust and historical UUID
availability, real Keycloak qualification, D12 wiring, atomicity and HTTP
security remain open. Production remains NO-GO.


### D12 revocation recovery claim foundation (V3.03B.4)

The internal Administration recovery coordination service locks the existing D12
client row, then reads the exact operation and locks the specialized revocation
row. It never creates missing rows. It requires matching historical ownership,
actor and correlation, REMOTE_IN_FLIGHT, permanent reservation, no unfinished
ordinary D12 or legacy activation/rotation, and the public Security historical
proof (including unfinished entitlements). The Security read uses its existing
separate read-only transaction; finalization must repeat the proof under the
Security identity lock. CAS increments the version for both initial claim and
explicit interrupted recovery. The old generic transition service cannot
complete or abandon a REVOCATION recovery claim. No provider I/O, automatic
expiry, identity mutation, audit write or finalization is performed here.

The quiescence callback is a trusted internal boundary, not an HTTP attestation.
It must independently verify stopped workers and, for reclaim, diagnosis of the
exact interrupted version, with competing mutations excluded throughout the
operation. It must be local and nonblocking. No production/runtime bean or
trusted quiescence source is delivered in this lot; the test-only callback is
not operational proof. The future orchestration must enforce ADMIN human session,
maintenance and verified quiescence before use. TX2 must use the mandatory
current-claim revalidation and atomic journal/audit writes; B.5 remains pending.
The independent IAM corroboration source remains unqualified. Tests on real
PostgreSQL and runtime security qualification are required; production NO-GO.


### Atomic revocation finalization foundation (V3.03B.5)

The dedicated internal TX2 service uses REQUIRES_NEW at the application boundary
and requires an active writable transaction with synchronization. It invokes the
B.4 mandatory current-claim revalidation, retaining D12 and specialized journal
locks. It validates the same claim-bound B.3 proof, expected realm, confinement
shape and evidence reference, with a maximum proof age of one minute (not a claim
expiry). A trusted local nonblocking quiescence check is required under lock and
again before commit. The B.6 caller must obtain the proof outside TX2 from the
actual qualified provider port, not construct a proof from request data.

A dedicated Administration JDBC CAS completes the specialized journal only for
the exact historical client/partner/correlation/actor and current D12 recovery
operation/version with the permanent reservation set. The existing D12 CAS
then completes that operation and increments its version. Security's public
MANDATORY audit writer repeats historical confinement proof under its identity
lock and appends the typed audit within TX2. No independent journal transaction,
provider call, identity mutation, barrier release, automatic retry or schema
change. A failure propagates and rolls back all three writes; TX1 remains durable.
The caller must invoke the proxied TX2 service and report success only after it
returns from commit; an uncertain response requires read-only diagnosis.

The disposable PostgreSQL test suite uses the real Security audit and JPA/JDBC
transaction manager, with test-only fault injection after both journal writes
and after a flushed audit, concurrent finalizers, and a deferred constraint
trigger to induce a physical commit failure. Runtime wiring, independent IAM
corroboration, operational quiescence, and HTTP session/CSRF qualification remain
pending. No new endpoint or runtime bean is enabled; production NO-GO.

### Revocation reconciliation orchestration (V3.03B.6)

The internal Administration use case accepts only the approved command fields.
It verifies ADMIN and maintenance, refuses any enclosing transaction, and obtains
an invocation-bound operational lease from a trusted internal source before TX1.
The source must independently establish genuine human session, isolated maintenance,
stopped workers, and exclusion of competing IAM mutations until TX2 completes.
Reclaim requires diagnosis of the exact interrupted version. The historical HTTP
attestation was necessary but insufficient in V3.03B.6; REC-02B retires this
request field. The trusted operational evidence requirement is unchanged.
No qualified concrete operational evidence source is delivered.
The Spring composition requires both existing Keycloak enablement and maintenance;
zero or ambiguous operational or IAM corroboration sources refuse before TX1.
Presence of a source bean is not qualification of that source.

The orchestration observes the exact D12 operation, invokes proxied TX1 with a
claim-bound local check, requests B.3 proof outside transactions, then invokes
proxied TX2 with the same lease and actor. Success is constructed only after TX2
returns from commit. No compensation, automatic retry, release of durable claim,
provider mutation, or new HTTP endpoint. A failure requires read-only diagnosis;
lease closure releases only operational exclusion, not D12 reservation. Genuine
human session/CSRF and qualified independent sources remain mandatory before
operational exposure. B.7 and C must qualify real wiring and runtime security.
Production NO-GO; no real incident reconciled by this delivery.

### Integrated business qualification (V3.03B.7)

The B.7 integration suite exercises the actual Spring composition, separate
transaction proxies, disposable PostgreSQL and real Keycloak read adapter
against a loopback HTTP simulator. Only the independent IAM and operational
evidence boundaries and current user/partner eligibility are test doubles.
The verifier observes the committed claim outside the caller transaction.
The suite checks ABSENT, DISABLED, refusal, interrupted reclaim, concurrency,
rollback on audit failure and no provider mutations. No real IAM proof, human
session/CSRF qualification or operational quiescence is established by these
tests. Execution evidence is pending. Production NO-GO.

### Conditional Spring composition qualification (V3.03B.7.1)

The isolated ApplicationContextRunner suite loads the actual Keycloak and
Administration composition configurations. It checks explicit and missing
enablement flags, zero and ambiguous operational/IAM source beans, and unique
source selection without treating bean presence as evidence. Rejected requests
assert no JDBC or Security evidence/audit interaction; direct provider calls
without corroboration must fail before transport. The unique-source scenario
uses denying test doubles; the successful integrated path remains in B.7.
No production code, runtime configuration, endpoint or migration changes.
Execution evidence is pending. Independent operational and IAM evidence and
HTTP security remain unqualified; production NO-GO.

### Secured reconciliation REST boundary (V3.03C)

The approved POST route requires the existing Keycloak and maintenance flags,
canonical persisted human ADMIN session, an authentication method recorded by
Security, and the actual Angular CSRF cookie/header pair. The default security
chain installs a route-only filter before CSRF and bearer processing and
excludes the route from bearer CSRF exemptions. An internal request marker
prevents invocation through alternate chains. No new security filter chain or
standalone servlet filter registration. Unknown, duplicate and malformed JSON
fields are refused. Typed state conflicts map to 409; unavailable proof and
uncertain transaction results to 503; provider authorization failures to 502.
No raw provider diagnostics are returned. Existing orchestration, proof sources
and durable claim semantics remain unchanged. Runtime qualification is pending;
no real independent IAM or operational evidence source is supplied, no provider
mutation is performed, and production deployment remains forbidden.

### Internal HTTP marker encapsulation (V3.03C.1)

Administration consumes only the read-only Security boundary via constructor
injection. Security owns the package-private marker implementation and its
package-private mutation methods. The existing route-specific filter establishes
the marker after its unchanged security checks and clears it in finally. The
public factory returns only the read-only contract; it does not register a new
filter or chain. Alternate chains without the marker remain denied. The tests
cover visibility, forged attributes, route/method binding, rejection and cleanup
on success and exception. Dynamic validation is pending; no production approval
or real IAM/operational evidence is implied.

### Complementary HTTP qualification (V3.03D.1)

The isolated MockMvc contexts reuse the actual V3.03C test composition and
production Security auto-configuration. They test explicitly disabled and absent
Keycloak/maintenance flags, actual dev, standalone and legacy OIDC alternative
chains, the enabled non-strict M2M runtime and refusal of a machine principal,
canonical established LOCAL/OIDC/LDAP sessions, CSRF variants and sanitized
conflict/uncertain-result mapping. The test session manager establishes synthetic
canonical principals; this does not qualify real provider login or LDAP access.
The use case is mocked; the HTTP-to-durable-state campaign belongs to V3.03D.2.
No runtime policy, contract, production code or provider mutation changes.
Execution evidence is pending; real independent evidence and operational
quiescence remain open. Production NO-GO.

### End-to-end HTTP reconciliation qualification (V3.03D.2)

The dedicated integration suite derives its fixtures from the validated B.7
source and exercises real Security session/CSRF, controller, current-user
resolution, orchestration, PostgreSQL/Flyway, transaction proxies and the
Keycloak HTTP adapter against a loopback simulator. Independent IAM and
operational evidence are synthetic; partner eligibility is a test double.
Checks include both confinement outcomes, replay, stale version, missing
evidence, provider failure and explicit reclaim, lost quiescence, audit rollback,
concurrent requests and rejected HTTP requests. No production configuration,
contract or migration is changed. Execution evidence pending; production NO-GO.

### Product-oriented revocation reconciliation (REC-01B)

Approved design orientations (project owner, 2026-12-10). This target replaces
maintenance-only D3A.1/C.1 design orientations for revocation, not the currently
running implementation. Earlier lot descriptions above record delivered behavior,
not additional requirements. Local qualification only; production remains NO-GO.
The existing implementation must remain fail-closed until the target is qualified.

| Decision | Target |
| --- | --- |
| REC-T01 | Extend existing Angular M2M administration; no separate module. |
| REC-T02 | Persistent incident consultation independent of global maintenance. |
| REC-T03 | Backend diagnostic, no manual SQL or Keycloak consultation in nominal flow. |
| REC-T04 | Explicit human ADMIN action, session and CSRF; no machine authentication. |
| REC-T05 | Avoid global restart and maintenance in nominal flow. |
| REC-T06 | Per-client exclusion where continuous internal and external fencing is proven. |
| REC-T07 | Preserve durable D12 CAS, TX1/TX2, permanent barrier and append-only audit. |
| REC-T08 | Prefer existing persistence for protected, resolvable evidence if sufficient. |
| REC-T09 | Remove replaced code, tests, configuration and active obsolete guidance. |
| REC-T10 | No new production dependency unless separately justified and approved. |
| REC-T11 | No automatic retry, expiry-based takeover or reinstatement. |
| REC-T12 | Local integrated qualification and explicit signoff before production decision. |

Use REC-T identifiers to avoid collisions with historical REC-D01–D17. The
approved orientations do not authorize new IAM grants, migrations or deployment.

**Nominal workflow.** Angular lists durable REVOCATION operations in UNRESOLVED
or RECOVERY_IN_FLIGHT with their specialized journal status, client, partner,
correlation and D12 version. Details show local facts and a fresh read-only
provider diagnostic when available. Diagnostics are not execution proof and do
not acquire a claim or write audit. An active, ambiguous or unavailable client
is not eligible. The operator confirms an exact version selected from the list;
no hand-entered SQL version or quiescence checkbox. Refresh on conflict or
uncertain outcome; never automatically resubmit. The existing POST remains the
only reconciliation mutation. Completed operations are not replayed.

**Ownership and consistency.** Administration owns consultation, orchestration,
provider mapping and journal persistence. Security exposes reviewed evidence and
audit ports; Bootstrap composes. No cross-module repository/entity access. TX1
claims the exact operation/version after checking historical ownership, permanent
reservation and absence of incompatible work. Provider reads occur outside SQL
transactions. TX2 repeats the local checks, completes both journals and appends
Security audit atomically. Preserve original actor and correlation; distinguish
recovery actor in protected audit provenance. No Keycloak or Security identity
mutation. No new lifecycle state or schema is approved here.

**Safety gates.** D12 alone does not fence external IAM administrators, existing
credentials or in-flight requests. Qualify actual realm/instance, authoritative
visibility, historical provider UUID for DISABLED, and continuous exclusion of
all competing writes to the target through physical TX2 commit. ABSENT requires
proved visibility and authoritative absence. A read of enabled=false or an empty
list is insufficient by itself. Keep evidence fresh, execution-bound, non-secret,
protected and resolvable by existing audit reference. Preserve the one-minute
proof age bound. Missing, stale or contradictory proof refuses. For interrupted
claims require independent diagnosis of the exact prior version; no time-based
reclaim. A failed TX2 rolls back journals and audit, preserving the durable claim.
The concrete fencing/visibility authority and evidence persistence choice are
implementation gates, not deemed solved by this design. If target isolation cannot
be proved, refuse the action; do not silently fall back to unsafe writes or global
maintenance. No new privileges are authorized.

**Cleanup sequence.** REC-02 inventories references, then consolidates duplicate
Keycloak transport/parsing where semantics match. REC-02B removes the obsolete
revocation request attestation from HTTP, command and validators; the activation
recovery contract is unchanged. Existing maintenance admission, independent proof,
lease callbacks and transactional checks remain until replacement is qualified. Candidates for removal once
replacement guarantees pass: IndependentKeycloakCorroborationAdapter,
IndependentKeycloakVisibilityPort, IndependentKeycloakEvidenceConfiguration,
LocalCorroborationEvidenceRetention and M2mRevocationOperationalEvidencePort
and their exclusive tests/configuration. The unwired invocation-binding
prototype and its exclusive synthetic tests are removed by REC-03B cleanup;
they were not a runtime fencing authority. The operational port and all
active admission and proof checks remain in force.
Review route-specific HTTP marker/filter against standard session security;
retain protections unless equivalent behavior is tested. Retain shared D12,
revocation service, historical Security evidence and atomic finalization. Do not
rewrite applied V705 or discard retained audit evidence. The maintenance flag is
shared with activation recovery and must not be deleted globally. Remove old
wiring and flags only after all consumers are checked. Avoid parallel permanent
workflows, mock success, orphaned tests, and dead configuration.

| Lot | Acceptance |
| --- | --- |
| REC-02 | Reference inventory, bounded refactor, no orphaned code/config, equivalent safety. |
| REC-03 | Contract-backed list/detail diagnostic and explicit reconciliation with qualified authority. |
| REC-04 | Existing M2M page extension, ADMIN session, no manual metadata entry, conflict refresh. |
| REC-05 | Real isolated local Keycloak and PostgreSQL, Angular integration, absence/disabled/refusal, concurrency, rollback, bypass and audit tests. |
| REC-06 | Explicitly authorized historical incident reconciliation via Angular; verify durable audit and closure. |

### REC-03A — Read-only consultation

List and detail use Administration-owned durable journals and Security's public
administrative identity query. The existing session boundary covers GET without
maintenance or CSRF; POST retains maintenance admission and CSRF. List does not
contact IAM. Detail uses strict bounded provider observations, never execution
proof. Empty or ambiguous provider lookup is UNKNOWN until authoritative visibility
is qualified. `canReconcile` is false until REC-03B qualifies execution authority.
No mutation, schema, role, flag or deployment change. Local validation pending.

Prior local lease tests (15, zero failures/errors/skips) and evidence, wiring,
reactor exit codes 0 were reported by the owner. They do not prove physical
exclusion. No historical incident action or production deployment is authorized.

### REC-03B — Read-path qualification increment (partial)

Dedicated HTTP tests exercise GET with maintenance disabled, human ADMIN
session, denied anonymous/bearer/restricted sessions, and malformed or missing
operation identifiers. PostgreSQL tests exercise exact filters, page ordering,
unresolved/interrupted/completed states, provider observations and preservation
of journals, barriers and audit. The HTTP 404 response follows the existing
Problem contract. Test execution remains to be recorded. No mutation admission,
IAM authority, operational fence, role, migration or deployment change. The
concrete continuous target exclusion and authoritative visibility remain open;
`canReconcile` stays false and existing POST protections remain in force.

### REC-03B — Bounded cleanup and operational handoff

Remove only the unwired invocation-binding prototype and its exclusive synthetic
unit tests, after a repository-wide reference check. This does not remove any
runtime authority or establish physical exclusion. Retain the operational and
visibility ports, conditional corroboration configuration, evidence retention,
D12, TX1/TX2, session/CSRF checks and maintenance admission. These are still
consumed by the existing reconciliation path; do not remove their configuration
or previously retained evidence. No new runtime authority is installed.

REC-04 read-only UI development may proceed independently. Execution remains
fail-closed; `canReconcile` remains false. Qualification of the actual IAM
administrative access restrictions, continuous exclusion and authoritative
visibility is handed to the operating/security teams. Any required runtime
implementation or replacement of active safeguards remains a prerequisite for
execution; an operational policy alone is not a qualified evidence source.
Production and historical incident mutation are not authorized by this cleanup.

### REC-04 — Existing Angular M2M administration

Extend the existing local ADMIN page with persistent revocation list, exact
filters, paging and explicit diagnostic refresh using the approved reconciliation
contract. The UI uses the existing same-origin session and Angular XSRF support.
Reconciliation requires an explicit confirmation of the selected operation and
exact observed safe-integer version, favourable local facts and backend advisory
eligibility. No operator-entered correlation or version, no blind retry. Clear
stale selection and reload the list after a command outcome. Existing page-level
mutation blocking is not lifted by reconciliation. Production remains NO-GO;
current runtime returns `canReconcile: false`. No authority or backend admission
change is introduced by this frontend increment. Validation pending.

### REC-05 — Validation intégrée et clôture technique

La campagne automatisée sur la révision `7d039266ab23dc7547fa31b1e41fdd22fe39912c` est déclarée réussie par le propriétaire du projet, avec un code de sortie 0.

La campagne LIVE sur la révision précédente `f394bc0f6732e7421b981b1cbceeab69adb0be73` a validé le parcours réel de consultation : session ADMIN locale, refus des accès anonymes et bearer, filtres, pagination, diagnostic et indisponibilité de l'action de réconciliation.

Les snapshots PostgreSQL et les observations Keycloak avant et après la campagne étaient identiques. Les trois incidents historiques ont été préservés.

Les observations fournisseur retournées par le backend étaient toutes UNKNOWN. La réussite de la consultation ne constitue donc pas une preuve de transport IAM backend opérationnel, de visibilité autoritative ou d'exclusion continue des mutations concurrentes.

Le seul changement entre les deux révisions concerne l'isolation de PartnerM2mRevocationEvidenceIT vis-à-vis de Keycloak. Les sept tests ciblés ont ensuite réussi sans erreur, échec ou omission.

### REC-06 — Clôture du périmètre technique et transfert opérationnel

Les développements du parcours de consultation et de diagnostic sont terminés. La qualification automatisée et la validation LIVE en lecture seule sont acquises sur les périmètres indiqués ci-dessus.

La réconciliation effective des révocations historiques reste bloquée. Aucune preuve opérationnelle synthétique, déclaration manuelle ou observation fournisseur isolée ne doit être utilisée pour autoriser une mutation.

Les protections existantes sont conservées : session humaine ADMIN, CSRF, admission maintenance pour la mutation, coordination D12, contrôle de version, transactions TX1/TX2, barrière permanente de révocation et audit append-only.

Le backend conserve `canReconcile: false`. La clôture documentaire ne modifie pas cette décision runtime.

La qualification de la visibilité IAM, de l'autorité indépendante et de l'exclusion continue est transférée aux responsables opérationnels et sécurité. Toute implémentation complémentaire nécessaire à la consommation de ces preuves devra faire l'objet d'une décision et d'une qualification distinctes.

La clôture technique ne vaut ni autorisation de réconciliation historique ni autorisation de production.

- Consultation et diagnostic : VALIDÉS.
- Réconciliation réelle : BLOCKED / NOT_RUN.
- Production de la capacité de réconciliation : NO-GO.

Les trois incidents historiques demeurent conservés sans modification de leur état.

## New-client native scope normalization

Administration retains the zero-default/optional-scope invariant at provisioning.
The local HF01 contract permits detaching only the automatically associated
`service_account` after confirmed creation of a disabled managed partner client,
with pre- and post-mutation verification. Existing clients and uncertain
creations are not repaired. Entitlement projection, D12 coordination, Security
authorization, activation and revocation rules are unchanged. See
[Keycloak outbound contract](../../contracts/external/keycloak-m2m-client-administration-integration-v1.md).
