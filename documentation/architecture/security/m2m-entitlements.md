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
