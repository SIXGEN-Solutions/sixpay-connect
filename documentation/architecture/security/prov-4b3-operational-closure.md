# PROV-4B.3A — Clôture opérationnelle préparatoire de l’activation M2M

**État documentaire : PRÉPARATION SEULEMENT — production NO-GO.**
Révision de départ : `3a81f8052fc641f2e3ae4fa2bd054f0676cc4c64`.
Contrat : `documentation/contracts/internal/partner-m2m-lifecycle-administration-api-v1.yaml`.
Ce lot n'ajoute aucun endpoint, permission, job, métrique exposée, schéma, mutation ou secret.

## Portée et autorités

Administration possède l'opération persistée `administration_m2m_activation_operations` ; Security possède
l'association machine/Partner, sa transaction et son audit ; Keycloak possède le client OAuth2.
`bootstrap` assemble les ports. La décision de mise en production revient aux autorités IAM/Security,
Architecture, SRE/Exploitation, responsable du contrat et métier ; **ce document ne délivre aucune approbation**.

Les six états stockés selon V803 + V804 sont : `STARTED`, `REMOTE_IN_FLIGHT`,
`REMOTE_CONFIRMED`, `SECURITY_IN_FLIGHT`, `UNKNOWN`, `COMPLETED`.
Un état `COMPLETED` n'est qu'une information persistée : il ne prouve pas à lui seul que les
conditions d'accès actuelles, les certificats, les scopes ni le partenaire sont encore valides.

## Diagnostic non mutatif

Lire `scripts/prov4b3_activation_diagnostics.sql` avec un compte **strictement en lecture seule**
sur une base autorisée. Le script fournit uniquement des totaux regroupés et des tranches d'ancienneté :
aucun clientId, correlationId, identité d'admin, jeton, secret ni donnée bancaire n'est exporté.
Il suppose le schéma PostgreSQL `sixpay` employé par les IT existants ; adapter le schéma uniquement
après vérification de la configuration de l'environnement. L'exécution SQL est une opération
locale à autoriser par le propriétaire de la base ; le patch Python n'y accède jamais.

Les agrégats doivent être interprétés **avec l'état du service, les traces d'audit et les lectures
autoritatives**, pas comme une preuve automatique de panne ou de fin d'activation.

## Tri et traitement des incidents

| État observé | Lecture prudente | Action autorisée par ce runbook |
|---|---|---|
| `STARTED` | Réservation créée ; pas de preuve d'exécution distante | Diagnostiquer les traces et l'ancien processus avant toute décision |
| `REMOTE_IN_FLIGHT` | PUT Keycloak éventuellement encore actif ou déjà appliqué | Isoler l'identité, vérifier absence d'exécution active ; **ne jamais relancer automatiquement** |
| `REMOTE_CONFIRMED` | Une phase distante a été confirmée précédemment | Vérifier Keycloak et Security indépendamment avant toute suite |
| `SECURITY_IN_FLIGHT` | Mutation Security ou commit d'audit peut être indéterminé | Vérifier transaction, lien et audit ; **pas de reprise aveugle** |
| `UNKNOWN` | Résultat incertain ; peut concerner Keycloak ou Security | Lire Keycloak + Security + audit ; investigation humaine obligatoire |
| `COMPLETED` | Confirmation enregistrée à l'époque | Contrôler les autorisations et la cohérence actuelles si incident signalé |

**Aucune commande UPDATE/DELETE, Flyway repair, re-enable, rollback Keycloak ou reprise générique n'est
prévue.** Ne pas utiliser l'ancienneté `updated_at` seule pour forcer une transition. Toute
procédure de réconciliation mutative ou de désactivation d'urgence doit recevoir une autorisation
séparée et un protocole approuvé. Un état `UNKNOWN` après la phase Security ne doit jamais être
résolu sur le seul indicateur `enabled=true` de Keycloak.

## Observabilité : spécification, pas instrumentation

Indicateurs candidats dérivables de la table par lecture : nombre d'opérations par état,
ancienneté par tranches, proportion en `UNKNOWN`, volumes de `*_IN_FLIGHT`.
Aucune fenêtre d'alerte, seuil temporel, alerte envoyée ou compteur applicatif n'est
encore approuvé ni livré dans ce lot. Avant de configurer une supervision récurrente,
faire approuver : fréquence, seuils, responsabilité d'astreinte, limitation des accès,
non-divulgation des identifiants et procédure de traitement des faux positifs.
Une alerte n'autorise jamais une mutation automatique.

## Preuves obligatoires avant la clôture PROV-4B.3B

Renseigner `documentation/architecture/security/prov-4b3-go-no-go-evidence.md`
avec des références non sensibles vers les preuves, la révision exécutée, la date et le décideur.
La matrice doit couvrir au minimum :

1. Tests PostgreSQL/Testcontainers réellement **exécutés**, non ignorés, avec migrations V702/V803/V804.
2. Interopérabilité sur un **véritable Keycloak** isolé (version, client owned, scopes effectifs,
   permissions `manage-clients`, erreurs et coupures).
3. Contrôle Payment HTTP de chaque parcours M2M contractuellement actif, y compris JWT déjà émis
   avant désactivation de l'association, avec absence de mutation bancaire/métier illicite.
4. Refus sans mTLS au point de terminaison réel, puis tests avec certificat conforme.
5. Gestion des secrets et rotation, isolation du realm, audit/traçabilité et accès admin.
6. Gestion documentée d'un crash en `*_IN_FLIGHT` sans timeout assimilé à un abandon.
7. Validations des responsables métier, architecture, sécurité/IAM, exploitation et contrat.

Les tests HTTP simulés de PROV-4B.2 ne prouvent pas les points 2, 3 ou 4.
Les workflows GitHub verts ne prouvent pas que les tests Testcontainers ont effectivement été
exécutés sans `Skipped`. Toute preuve manquante vaut **NO-GO**, jamais succès implicite.

## Commandes de validation à lancer par le propriétaire

Depuis `backend/` :

```powershell
mvn -pl administration -am test "-Dtest=KeycloakM2mActivationHttpTest" "-Dsurefire.failIfNoSpecifiedTests=false"
mvn -pl bootstrap -am -Pfull-tests verify "-Dit.test=PartnerM2mActivationPostgreSqlIT" "-Dsurefire.failIfNoSpecifiedTests=false" "-Dfailsafe.failIfNoSpecifiedTests=false"
mvn verify
```

Depuis la racine :

```powershell
py scripts/verify_documentation_contract_references.py
py scripts/verify_repository_hygiene.py
py scripts/verify_documentation_final.py
py scripts/verify_baseline.py
git diff --check
git status --short
```

Vérifier les rapports Surefire/Failsafe : nombre de tests exécutés et ignorés.
La validation réelle Keycloak, JWT et mTLS s'effectue **séparément** dans un laboratoire autorisé.
Si l'environnement manque : `BLOCKED_ENVIRONMENT` ; si une validation exécutée échoue :
`FAILED_REPOSITORY`. Sans preuves complètes : **NO-GO production**.
