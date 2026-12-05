# PROV-4A — Cycle de vie des identités techniques M2M (proposition)

**Statut : PENDING_APPROVAL / REFERENCE_ONLY / codeGenerationAllowed=false.**
Révision de référence : `feat/repository-baseline-consolidation-cucumber` à
`e48bc9a316e3ad1294e1eea09029fadd8c8cc67e`.

Ce document propose des décisions pour revue ; il ne constitue ni une
modification de la politique de sécurité ni un contrat permettant de générer du
code. Le lot PROV-3C reste limité au provisionnement **disabled-only**.

## 1. Faits observés dans la révision de référence

- `administration` orchestre le use case `PartnerM2mProvisioningUseCase`
  et l'adaptateur REST fournisseur `KeycloakM2mClientAdministrationAdapter`.
- `security` possède l'association `machineSubject` / `partnerIdentifier`,
  l'autorisation ADMIN et les audits de création/désactivation.
- `bootstrap` compose les ports ; il ne porte pas de règles métier.
- Le use case Security actuel offre `createDisabled`, `findAdministrative`,
  `disable`. Il n'offre **pas** `enable`.
- L'adaptateur Keycloak fournit `findExact`, `createDisabled`, `disable`.
  Aucun endpoint d'activation n'est autorisé par PROV-2B ou PROV-3C.
- Le filtre de paiement M2M valide le JWT et utilise la claim `azp` comme
  `machineSubject`. L'association au Partner et les scopes sont des contrôles
  distincts. Les exigences mTLS au gateway restent à valider.
- Les privilèges Keycloak (`manage-clients`), l'isolation du realm,
  les scopes hérités, la protection des secrets et leur rotation sont des
  prérequis de sécurité non clôturés.

## 2. Agrégats et autorités : ne pas confondre les états

**Keycloak** est le système d'autorité pour le client OAuth2 et son état
`enabled`. **Security** est responsable du lien machine / Partner et de son
état. **Partner** reste responsable du statut du partenaire.

Le futur état métier agrégé **ne peut pas être déduit du seul booléen Keycloak**.
Une activation éventuelle ne peut être déclarée complète que si les deux
ressources sont vérifiées, le Partner actif, les autorisations effectives
contrôlées et les exigences de frontière de déploiement satisfaites.

Il n'existe aujourd'hui aucun statut métier agrégé persistant approuvé pour
`PENDING_ACTIVATION`, `PARTIAL`, `UNKNOWN`, `SUSPENDED` ou `REVOKED`.
Ces noms sont des **étiquettes de conception proposées**, pas des champs,
colonnes, tables, énumérations ni transitions implémentées.

## 3. Matrice de transitions : pour revue, non autorisée en production

| Transition proposée | Préconditions à approuver | État cible attendu | Décision |
|---|---|---|---|
| Provisionnement initial | ADMIN, Partner actif, absence de conflit | Keycloak disabled + association disabled | Déjà PROV-3A/3C ; pas d'activation |
| `DISABLED -> ACTIVE` | Décision IAM, contrôle scopes/mTLS, identité propriétaire, audit et plan d'échec partiel | Deux ressources actives et vérifiées | **TO_DEFINE / NON APPROUVÉ** |
| `ACTIVE -> DISABLED` | Autorité administrateur, audit, impact des tokens déjà émis | Accès effectivement refusé | **TO_DEFINE / NON APPROUVÉ** ; fonctions partielles existantes |
| `DISABLED -> ACTIVE` après échec | Réconciliation autoritative, vérification de toutes les préconditions | Aucun accès tant que les preuves manquent | **TO_DEFINE / NON APPROUVÉ** |
| Rotation de secret | Coffre, délivrance hors logs, procédure d'invalidation et chevauchement | Nouveau secret géré par système autorisé | **TO_DEFINE / NON APPROUVÉ** |
| Révocation d'urgence | Isolation des clients, traitement des tokens déjà émis, audit | Aucun paiement autorisé | **TO_DEFINE / NON APPROUVÉ** |
| Changement de Partner | Analyse métier et risque de réassignation | Refus par défaut | **INTERDIT dans le workflow actuel** |

**Invariants proposés :** aucun client `enabled=true` ne doit donner des
permissions Payment par accident ; le marqueur Keycloak n'est pas une preuve
cryptographique de propriété ; aucune erreur 5xx/timeout ne vaut succès ;
aucun POST/PUT aveugle après issue fournisseur inconnue ; aucune création
supplémentaire de lien machine/Partner en cas de retry.

## 3 bis. Lecture du schéma conceptuel (proposition non approuvée)

Les deux occurrences de `DISABLED` dans le schéma de discussion représentent
**le même état**, observé avant une activation éventuelle ou après une
opération de désactivation. Elles ne définissent pas deux statuts métier
persistants distincts. Les transitions `DISABLED -> ACTIVE` et
`ACTIVE -> DISABLED` restent **TO_DEFINE / NON APPROUVÉES**.

La mention « accès révoqué » ne peut pas être déduite du seul état
`enabled=false` dans Keycloak ni du seul état désactivé de l'association
Security : des JWT déjà émis peuvent rester valides jusqu'à leur expiration,
selon les contrôles effectivement appliqués par SIXPAY et sa frontière de
déploiement. Une désactivation ne sera déclarée effective qu'après preuve du
refus des accès concernés, y compris avec un jeton préexistant. Le mécanisme
exact reste à approuver avant PROV-4B.

Ce schéma reste volontairement simplifié : il ne modélise pas les issues
partielles, inconnues ou en attente de réconciliation. Aucun nouveau statut,
champ, endpoint ou mécanisme de révocation n'est créé par cette clarification.

## 4. Orchestration à concevoir avant PROV-4B

1. Définir précisément les préconditions IAM/architecture et les autorités de
   chaque décision. Ne pas créer de nouveau droit sans approbation.
2. Déterminer l'ordre d'activation, la fenêtre de risque et le traitement
   des états intermédiaires. La transaction locale Security ne couvre pas
   l'état distant Keycloak.
3. Décider si un état d'orchestration durable est nécessaire ; migration,
   schéma, planification et retries exigent une approbation séparée.
4. Définir les lectures autoritatives avant chaque mutation et après écriture.
   Les pertes de réseau doivent être traitées comme `UNKNOWN_OUTCOME`.
5. Interdire la publication d'une réussite opérationnelle tant que l'état
   effectif n'est pas prouvé. Distinguer activation technique et droit Payment.
6. Décider comment la désactivation bloque l'accès avec des JWT déjà émis ;
   le simple booléen `enabled=false` dans Keycloak ne prouve pas que tous les
   tokens existants sont devenus invalides.

## 5. Obligations préalables de sécurité / intégration

- Appropriation de `manage-clients` et isolation du realm M2M par IAM ;
  essais négatifs sur clients non possédés et autres realms.
- Vérification des scopes par défaut / hérités, mappers de jetons et audience.
- Coffre de secrets, rotation, révocation, transport TLS et audit sans secrets.
- Vérification de la politique M2M JWT et de la frontière mTLS pour Payment.
- Matrice de permissions humaines (ADMIN) et séparation des responsabilités.
- Tests de concurrence, d'idempotence, de récupération après panne et de
  propagation effective de la révocation.

## 6. Contrat et décisions attendues

Le contrat placeholder
`partner-m2m-lifecycle-administration-api-v1` est référencé dans
`documentation/contracts/CONTRACT_REGISTRY.yaml` avec
`approvalStatus: PENDING_APPROVAL`, `generationPolicy: REFERENCE_ONLY` et
`codeGenerationAllowed: false`. **`paths: {}` signifie : aucune route décidée.**

Les décideurs métier, architecture, sécurité/IAM et exploitation doivent
statuer sur : ordre de transition ; états persistants ou non ; définition de
l'activation effective ; autorisations ; audit ; API exacte ; erreur et retry ;
secret lifecycle ; certificats mTLS ; scope Payment ; processus de déploiement.

**Sortie de PROV-4A :** spécification et contrat **soumis pour décision**, pas
API générée, ni activation, ni modification de sécurité ou d'infrastructure.

## 6 bis. PROV-4B — Dossier de décision pour activation contrôlée (NON APPROUVÉ)

> **Proposition seulement.** Cette section n'approuve ni activation, ni
> nouvelle permission, ni endpoint, ni migration, ni génération de code.
> L'entrée `partner-m2m-lifecycle-administration-api-v1` demeure
> `PENDING_APPROVAL` / `REFERENCE_ONLY` / `codeGenerationAllowed: false`.

### Frontières et capacités existantes

- **Administration** détient le cas d'usage de provisionnement M2M et le port
  sortant Keycloak, aujourd'hui limités aux créations désactivées, lectures et
  désactivations. Ne pas réutiliser `createDisabled` pour activer.
- **Security** détient le lien `machineSubject` (`azp`) / `partnerIdentifier`,
  ses mutations transactionnelles et son audit. Le port public ne propose pas
  encore de méthode `enable`.
- **Partner** détient le statut du partenaire, consulté via les surfaces
  publiques d'éligibilité existantes.
- **Bootstrap** assemble uniquement les dépendances entre modules.
- **Payment** conserve les contrôles M2M de scopes, de liaison au partenaire et
  de politique de transport ; aucun droit Payment n'est conféré par ce document.

### Décisions bloquantes (à documenter et approuver avant du code)

| ID | Décision nécessaire | Risque ou preuve attendue | Autorité |
|---|---|---|---|
| P4B-01 | Définition de l'état « effectivement actif » et politique de rejet des JWT déjà émis | Client Keycloak actif ≠ autorisation Payment ; preuve de refus après révocation | Security/IAM + Architecture |
| P4B-02 | Ordre Keycloak / Security, états intermédiaires, compensation et récupération des `UNKNOWN_OUTCOME` | Ne jamais déclarer le succès sans deux lectures autoritatives ; jamais de retry aveugle | Architecture + Exploitation |
| P4B-03 | Besoin d'un journal d'orchestration durable, de verrouillage, d'idempotence et éventuelle migration | Concurrence, panne entre systèmes, reprise après redémarrage | Architecture + DBA + Security |
| P4B-04 | Périmètre exact des privilèges `manage-clients`, isolation du realm et preuve d'ownership | Le marqueur applicatif seul ne protège pas un realm compromis | Security/IAM |
| P4B-05 | Scopes hérités et par défaut, audience, mappers, identité `azp`, et mTLS gateway | Aucune permission Payment accidentelle | Security/IAM + Exploitation |
| P4B-06 | Modèle d'autorisation humaine et audit de chaque décision positive/négative | ADMIN ne suffit pas nécessairement à couvrir la séparation des tâches | Product + Security/IAM |
| P4B-07 | API exacte, requête, réponse, statuts HTTP, idempotence et erreurs | Le contrat physique a actuellement `paths: {}` | Contract owner + Architecture |
| P4B-08 | Politique de secret, stockage externe, création initiale, rotation et révocation | Les secrets ne doivent jamais figurer dans une réponse ou un journal | Security/IAM + Exploitation |

### Conditions proposées de disponibilité à l'implémentation

1. Décisions P4B-01 à P4B-08 signées par leurs responsables, sans présumer leur issue.
2. Contrat physique détaillé et registre alignés, avec approbation explicite ;
   seule cette décision peut faire évoluer `codeGenerationAllowed`.
3. Scénarios déterministes approuvés : refus non-ADMIN, partenaire inactif,
   ownership incorrect, client distant absent ou actif, scopes hérités,
   timeout/5xx après mutation, double commande, concurrence, panne de base,
   audit impossible, et lecture autoritative incohérente.
4. Validation d'intégration prévue avec Keycloak réel jetable et PostgreSQL ;
   couverture de révocation des JWT préexistants et de la frontière mTLS.
5. Aucun déploiement production sans autorisation distincte et preuves IAM/Ops.

**Statut de ce dossier : TO_DEFINE / PENDING_APPROVAL.**

## 7. Validation à exécuter par le propriétaire du dépôt

Depuis la racine du projet :

```powershell
py scripts/verify_documentation_contract_references.py
py scripts/verify_repository_hygiene.py
py scripts/verify_baseline.py
git diff --check
git status --short
```

N'exécuter de génération Java, migration, changement de configuration ou
activation M2M qu'après décisions et approbations de contrat explicites.
