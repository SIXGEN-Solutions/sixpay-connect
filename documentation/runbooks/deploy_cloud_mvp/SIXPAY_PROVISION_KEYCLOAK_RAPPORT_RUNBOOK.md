# SIXPAY CONNECT — PROV-4C.6 — Rapport d'exécution et runbook Vault / Keycloak

**Date du dossier :** 5 décembre 2026  
**Repository :** `SIXGEN-Solutions/sixpay-connect`  
**Branche sélectionnée :** `feat/repository-baseline-consolidation-cucumber`  
**HEAD GitHub observé :** `926c965cfd14cbe17f21302875567c341abb2369`  
**Mode :** analyse GitHub en lecture seule + reconstitution des essais locaux à partir des sorties communiquées par l'opérateur  
**Statut :** `READY_FOR_PROJECT_ANALYSIS` (sources et révision GitHub vérifiées) ; succès d'intégration **constaté d'après les traces de laboratoire**, sans nouvelle exécution des tests dans le présent dossier ; **aucun GO production**.

> **Périmètre d'autorité.** Le présent document n'est pas une modification du dépôt. Il distingue (a) code et contrats inspectés sur le SHA demandé, (b) sorties de commandes transmises au fil du laboratoire, et (c) tests encore à exécuter. Il ne contient aucun token, mot de passe ni client secret.

## 1. Synthèse exécutive

Le lot PROV-4C.6 réalise l'adaptateur concret `M2mRotationVaultPort` avec HashiCorp Vault KV v2, accès AppRole restreint, contrôle CAS et attestation indépendante d'adoption. La chaîne intégrée locale a abouti à `OVERLAP_CONFIRMED` puis `COMPLETED` pour un client créé par SIXPAY. Le secret courant promu a été accepté par Keycloak, aucun `pending` n'a subsisté, et la désactivation du feature flag a entraîné l'absence de l'endpoint de rotation (OpenAPI puis HTTP 404 avec session ADMIN). Cela **ne démontre pas** encore les tests exhaustifs de concurrence, résilience, sécurité Payment, mTLS ou les gates CI canoniques.

**Décision :** PROV-4C.6 terminé **sur le parcours nominal du laboratoire**, conservé désactivé pour le MVP. Poursuivre PROV-4C-V avant PROV-4D puis PROV-5 / PROV-FINAL.

## 2. Révision, traçabilité et évolution Git

- GitHub a retourné le HEAD de la branche exactement égal à `926c965cfd14cbe17f21302875567c341abb2369` (message : `Lot 1 — PROV-4C.6 : implémentation HashiCorp Vault`).
- Le manifeste `MASTER_PROMPT_INPUT_MANIFEST.yaml` annonce le `baselineCommit` `09642ffaad0b1b0b6d2c16968866fb28f0162ab0` : GitHub compare le rapporte ancêtre (`ahead_by=392`, `behind_by=0`). Ce baseline **n'est pas** une révision de travail.
- Depuis le précédent SHA de laboratoire `e2df389f55074fa267c22f0cf15f97b90d858379`, la branche a progressé d'**un commit** (`ahead_by=1`, `behind_by=0`) ; **17 fichiers** changés.
- Ce commit ajoute `infrastructure/sixpay-vault/` (Compose, bootstrap, politiques, scripts de preuve et README), complète `application-standalone.yml` (`administration.keycloak.enabled=true`, `administration.m2m-rotation.enabled=false`) et comporte des corrections ponctuelles dans les contrôleurs et adaptateurs de persistance Administration. Ne pas reprendre les fichiers de l'ancien SHA comme référence.
- Références consultées : `AGENTS.md`, `ENGINEERING_CONTEXT.md`, manifeste, sources `alwaysLoad` disponibles sous leur alias projet (complément GitHub pour la matrice technologique, le registre de contrats et le master prompt), adaptateur Java, configuration, contrat de rotation, scripts et README sur le SHA sélectionné.
- **Écarts documentaires constatés :** `documentation/architecture/security/prov-4c6-local-vault-rotation.md` indique toujours « non validée dynamiquement » (statut antérieur aux essais), et le contrat OpenAPI contient une limitation « VAULT_PROVIDER_NOT_YET_SELECTED » devenue historiquement obsolète pour le laboratoire ; toute mise à jour du contrat ou de son registre exige décision/revue humaine. Le README du laboratoire mentionne par endroits `D:\SIXGEN_SOLUTIONS\project\...` (singulier), alors que le répertoire local réellement utilisé est `D:\SIXGEN_SOLUTIONS\projects\...`.

## 3. Architecture opérationnelle réellement implémentée

```text
ADMIN humain (session LOCAL + cookie CSRF)
  └─ POST /internal/api/v1/administration/m2m-lifecycle/rotations
       └─ Administration : réservation d'opération durable en PostgreSQL
            ├─ Security : partenaire, association machine, contrôles métier
            ├─ Keycloak Admin REST : nouveau secret + vérification overlap
            └─ M2mRotationVaultPort / HashicorpVaultM2mRotationAdapter
                 ├─ AppRole SIXPAY : credentials KV v2 (lecture/écriture CAS)
                 └─ Attestations KV v2 : lecture seule
Opérateur habilité distinct ──(preuve réelle d'adoption)──> Vault token attestation
  └─ POST /.../rotations/finalizations (ADMIN SIXPAY)
       ├─ vérifie l'attestation
       ├─ invalide le secret précédent Keycloak
       ├─ vérifie ancien refusé / nouveau accepté
       └─ promeut pending -> current dans un document CAS
```

**Propriété des couches :** adaptateur et logique métier dans `backend/administration`, configuration conditionnelle Spring, `bootstrap` pour la composition uniquement ; `security` fournit les contrôles et associations par surfaces approuvées. Aucune API de distribution de secrets n'a été créée. L'intégration Vault est **locale uniquement**.

**Opérations de l'adaptateur :**

| Port | Effet vérifié dans le code |
|---|---|
| `requireReady` | Effectue une lecture authentifiée réelle du document KV ; ne se contente pas de `health`. |
| `current` | Retourne le secret courant uniquement à l'orchestrateur. |
| `stage` | Vérifie l'absence de `pending`, stocke le nouveau avec `pending_correlation_id` via CAS de version existante. |
| `pending` | Retourne le secret en attente pour la corrélation exacte. |
| `requireAdopted` | Lit l'attestation indépendante, vérifie identités, `adopted=true` et `adopted_by` non vide. |
| `promote` | Revérifie l'attestation, promeut le pending et efface les champs de staging via un seul CAS. |

**Structure KV v2** : `secret/data/sixpay/m2m/credentials/<base64url(partnerIdentifier)>/<base64url(clientId)>`, champs `client_id`, `partner_identifier`, `current_secret`, `pending_secret`, `pending_correlation_id`. Attestation séparée sous `.../adoptions/<partner>/<client>/<correlation>` (trois segments base64url), champs `client_id`, `partner_identifier`, `correlation_id`, `adopted`, `adopted_by`.

**Invariants de sécurité :** pas de credential dans API, journaux ni PostgreSQL ; pas de retry aveugle après issue indéterminée ; aucune génération d'attestation par l'AppRole applicatif ; refus de la promotion sans adoption ; `enabled=false` supprime l'assemblage et le contrôleur de rotation.

## 4. Mise en place de HashiCorp Vault — reproductibilité sur labo neuf UNIQUEMENT

### 4.1 Pré-requis et topologie

Environnement observé : Windows/PowerShell et Docker Desktop ; Keycloak 26.8.1 sur `http://127.0.0.1:8180` (realm `sixpay-m2m-local`) ; backend SIXPAY local sur `http://127.0.0.1:8080` ; Vault `hashicorp/vault:1.21` en mode **dev** sur `http://127.0.0.1:8200` (seulement loopback, sans TLS), PostgreSQL local. Ce laboratoire est **jetable** : un redémarrage/recréation du conteneur Vault dev perd les valeurs. Éviter tout redémarrage Vault pendant une opération en attente.

Chemin local réel :

```powershell
cd D:\SIXGEN_SOLUTIONS\projects\sixpay-connect\infrastructure\sixpay-vault
```

### 4.2 Initialisation (pour une installation vierge, NE PAS répéter sur le labo validé)

Commandes du runbook versionné (`README.md`) ; l'historique complet de leur sortie terminal n'a pas été fourni, mais le succès du bootstrap/AppRole a été confirmé par les contrôles ultérieurs :

```powershell
docker compose config --quiet
docker compose up -d
docker compose ps
py .\bootstrap_vault.py --dry-run
py .\bootstrap_vault.py --apply
```

Le Compose expose **uniquement** `127.0.0.1:8200:8200`, lance `vault server -dev`, utilise un token root de dev dans `.env` ignoré par Git. `bootstrap_vault.py --apply` prépare le moteur `secret` en KV v2, active AppRole, charge deux politiques distinctes et écrit les valeurs privées dans `.env.runtime` (également ignoré). `--apply` réutilise les identifiants encore valides au lieu de les régénérer lorsque possible.

Vérifications disponibles :

```powershell
docker exec sixpay-m2m-vault vault status
py .\PROV_4C6_verify_vault_permissions_fixed.py --lab-dir .
```

Le contrôle de permissions a été rapporté `[PASS]` au cours du laboratoire, mais ses sous-cas détaillés ne sont pas reproduits dans les journaux finaux ci-dessous ; ils restent à joindre au dossier PROV-4C-V.

### 4.3 Politiques de séparation des fonctions

`policies/sixpay-m2m-rotation.hcl` :

- `secret/data/sixpay/m2m/credentials/*` : `read`, `create`, `update` ;
- `secret/data/sixpay/m2m/adoptions/*` : **`read` seulement**.

`policies/sixpay-m2m-adoption-admin.hcl` :

- `secret/data/sixpay/m2m/adoptions/*` : `create`, `update`, `read` ;
- **aucun droit sur les credentials**.

Les valeurs de `.env.runtime` sont : `SIXPAY_VAULT_ROLE_ID`, `SIXPAY_VAULT_SECRET_ID`, `SIXPAY_VAULT_ADOPTION_ADMIN_TOKEN`. Les deux premiers sont injectés côté SIXPAY dans `SIXPAY_ADMINISTRATION_M2M_ROTATION_VAULT_ROLE_ID` et `_SECRET_ID`. Le troisième est utilisé uniquement par l'opérateur d'attestation. **Ne pas transmettre, afficher, committer ni inclure dans une capture** ces valeurs.

### 4.4 Configuration IntelliJ — activation temporaire et retour arrière

Dans **Run → Edit Configurations → Environment variables**, pour l'instance isolée uniquement :

```properties
SIXPAY_ADMINISTRATION_KEYCLOAK_ENABLED=true
SIXPAY_ADMINISTRATION_KEYCLOAK_BASE_URL=http://127.0.0.1:8180
SIXPAY_ADMINISTRATION_KEYCLOAK_REALM=sixpay-m2m-local
SIXPAY_ADMINISTRATION_KEYCLOAK_ADMIN_CLIENT_ID=sixpay-m2m-admin
SIXPAY_ADMINISTRATION_KEYCLOAK_ADMIN_CLIENT_SECRET=<VALEUR_PRIVEE_LOCALE>
SIXPAY_ADMINISTRATION_M2M_ROTATION_ENABLED=true
SIXPAY_ADMINISTRATION_M2M_ROTATION_VAULT_ADDRESS=http://127.0.0.1:8200
SIXPAY_ADMINISTRATION_M2M_ROTATION_VAULT_MOUNT=secret
SIXPAY_ADMINISTRATION_M2M_ROTATION_VAULT_PREFIX=sixpay/m2m
SIXPAY_ADMINISTRATION_M2M_ROTATION_VAULT_ROLE_ID=<VALEUR_SIXPAY_VAULT_ROLE_ID>
SIXPAY_ADMINISTRATION_M2M_ROTATION_VAULT_SECRET_ID=<VALEUR_SIXPAY_VAULT_SECRET_ID>
```

Ne pas injecter des secrets dans la configuration suivie par Git. Au terme de l'essai : remettre **`SIXPAY_ADMINISTRATION_M2M_ROTATION_ENABLED=false`**, redémarrer, vérifier health, OpenAPI et route HTTP. `application-standalone.yml` versionné porte déjà `sixpay.administration.m2m-rotation.enabled: false` sur le SHA demandé. **Le flag en production MVP doit rester `false`.**

## 5. Keycloak — configuration, finalité et contrôles

### 5.1 Realm et clients

- Realm laboratoire : `sixpay-m2m-local`, serveur `127.0.0.1:8180`, Keycloak local Docker.
- Client administrateur séparé : `sixpay-m2m-admin` avec authentification `client_credentials`, rôle service account dans `realm-management` pour `query-clients`, `view-clients`, `manage-clients`. Le test local a rapporté : `[OK] Authentification M2M Keycloak reussie` et `[PASS] Keycloak Admin API : consultation du client autorisee` ; le provisionnement ultérieur a apporté une preuve pratique supplémentaire de gestion client via SIXPAY. Le modèle de privilèges de production reste à auditer.
- Client historique `sixpay-partner-test` : **non éligible** à la rotation gérée SIXPAY (marqueur d'ownership manquant et/ou scopes optionnels non vides). Il ne faut pas utiliser son secret pour le client ci-dessous.
- **Client de référence créé pour ce lot :** `sixpay-m2m-prov4c6-lab-01`, partenaire `TRESOR-INS-2026` (Tresor PAY, `ACTIVE`, id local `6fe4fd50-1321-4757-9034-74a4a9f141a5`).

### 5.2 Provisionnement et activation contrôlés par SIXPAY

La commande PowerShell POST a été exécutée sous session ADMIN et CSRF via `POST /internal/api/v1/administration/m2m-provisioning`, corps :

```json
{"clientId":"sixpay-m2m-prov4c6-lab-01","partnerIdentifier":"TRESOR-INS-2026","correlationId":"prov4c6-lab-provision-01"}
```

**Résultat effectivement observé :** `keycloakEnabled=false`, `machineAssociationEnabled=false`. La création désactivée évite tout accès Payment implicite. La route `POST /internal/api/v1/administration/m2m-lifecycle/activations` a ensuite été appelée avec corrélation `prov4c6-lab-activation-01` ; résultat **`keycloakEnabled=true`, `machineAssociationEnabled=true`**. Les captures Keycloak montrent le client et son état activé.

### 5.3 Éligibilité au cycle de rotation

**Commande exécutée et réussie :**

```powershell
py .\PROV_4C6_keycloak_rotation_eligibility.py --keycloak-dir "D:\SIXGEN_SOLUTIONS\projects\sixpay-connect\infrastructure\docker\m2m-keycloak" --client-id "sixpay-m2m-prov4c6-lab-01"
```

**Sortie terminal fournie :**

```text
[OK] enabled
[OK] SIXPAY ownership marker
[OK] fullScopeAllowed=false
[OK] defaultClientScopes empty
[OK] optionalClientScopes empty
[OK] serviceAccountsEnabled=true
[OK] publicClient=false
[INFO] No Keycloak secret, token, client payload or credential was printed
[INFO] Partner active status, Security association, revocation and PostgreSQL operation state not tested
[PASS] Keycloak-side eligibility criteria observed; SIXPAY-side checks still required
```

Cette vérification n'est **pas** un test des autorisations Payment, des JWT déjà émis ou des opérations PostgreSQL : ces points appartiennent au lot suivant.

## 6. Journal des essais : commandes, anomalies rencontrées et corrections

> Les commandes ci-dessous sont celles dont **la réussite est visible dans les échanges** ; les procédures présentées uniquement dans un README sont identifiées à part. Les tests ne sont pas rejoués pour construire ce rapport. Ne relancer **aucune mutation** de ce cycle sur les identifiants/corrélations déjà consommés.

### 6.1 Préprovisionnement Vault CAS=0

```powershell
py .\bootstrap_vault.py --seed-current --client-id "sixpay-m2m-prov4c6-lab-01" --partner-identifier "TRESOR-INS-2026"
```

Résultat : `[OK] Initial TEST credential seeded once via KV v2 CAS=0 (secret not displayed)` ; document initial **KV v2 version 1**.

Première vérification du secret :

```powershell
py .\PROV_4C6_verify_keycloak_vault_current.py --lab-dir . --client-id "sixpay-m2m-prov4c6-lab-01" --partner-identifier "TRESOR-INS-2026"
```

Résultat initial : `[FAIL] Vault current credential was NOT accepted by Keycloak`. **Cause plausible :** erreur de valeur saisie ; la cause exacte n'a pas été établie par une trace technique. Une première tentative a également échoué car le fichier Python n'était pas présent sur le disque local ; ce problème a été corrigé avant l'exécution.

### 6.2 Réconciliation contrôlée sans rotation

```powershell
py .\PROV_4C6_reconcile_managed_lab_client.py --lab-dir . --dry-run
```

Résultat : AppRole OK ; document exact **version 1**, aucun pending ; aucune écriture.

```powershell
py .\PROV_4C6_reconcile_managed_lab_client.py --lab-dir . --apply
```

- Première tentative : `[FAIL] Secret saisi refusé par Keycloak : Vault inchangé`.
- Deuxième tentative : `[OK] Secret saisi accepté par Keycloak` ; `[OK] Secret précédent Vault refusé : réconciliation justifiée` ; confirmation explicite `RECONCILE sixpay-m2m-prov4c6-lab-01` ; `[PASS] VAULT-3 : secret courant réconcilié (KV v2 version 2) et accepté par Keycloak`.

**Le secret courant était désormais validé.** Les validations refusées n'ont pas modifié Vault ; **ne jamais refaire `--seed-current` sur ce chemin existant**.

### 6.3 Rotation intégrée et overlap

L'instance IntelliJ isolée a été lancée avec les paramètres Vault et flag temporairement à `true`. Authentification : `POST /api/v1/auth/login` en session LOCAL ADMIN avec cookie `JSESSIONID` et `XSRF-TOKEN`; vérification `GET /api/v1/auth/me` ; en-tête `X-XSRF-TOKEN` lors des POST. Sortie : `[PASS] Session ADMIN et CSRF valides`. La première session avait dû être renouvelée après redémarrage (une ancienne session renvoyait 401).

**Appel réussi, une seule fois :**

```http
POST http://127.0.0.1:8080/internal/api/v1/administration/m2m-lifecycle/rotations
Content-Type: application/json
```

```json
{"clientId":"sixpay-m2m-prov4c6-lab-01","partnerIdentifier":"TRESOR-INS-2026","correlationId":"prov4c6-lab-rotation-01"}
```

Sortie : `status=OVERLAP_CONFIRMED`. L'ancien et le nouveau secrets ont ensuite été vérifiés par une preuve indépendante :

```powershell
py .\PROV_4C6_verify_overlap_and_attest.py --lab-dir . --verify
```

```text
[OK] Vault pending document for expected client, partner and correlation; version=3
[OK] Existing Keycloak secret authenticates
[OK] Pending Keycloak secret authenticates
[PASS] Keycloak overlap and Vault pending verified; NO adoption attested
```

### 6.4 Attestation distincte et finalisation

```powershell
py .\PROV_4C6_verify_overlap_and_attest.py --lab-dir . --attest
```

Résultat : reprise des trois contrôles d'overlap ; confirmation opérateur `ADOPTED sixpay-m2m-prov4c6-lab-01`, `adopted_by=admin` ; `[PASS] Independent Vault administrator adoption attestation committed and read back`.

**Important :** cette sortie prouve l'écriture et la relecture d'une attestation opérateur. Elle ne prouve pas, à elle seule, qu'une intégration externe réelle a installé et utilisé le nouveau secret : cette adoption métier doit être étayée indépendamment au stade de l'homologation. La procédure de distribution ne fait pas partie de PROV-4C.6.

**Finalisation réussie, une seule fois :**

```http
POST http://127.0.0.1:8080/internal/api/v1/administration/m2m-lifecycle/rotations/finalizations
Content-Type: application/json
```

```json
{"clientId":"sixpay-m2m-prov4c6-lab-01","partnerIdentifier":"TRESOR-INS-2026","correlationId":"prov4c6-lab-rotation-01"}
```

Résultat API : **`COMPLETED`**. L'orchestrateur prévoit le rejet de l'ancien secret, l'acceptation du nouveau et la promotion CAS ; une preuve terminale distincte de rejet de l'ancien secret **après** finalisation n'a pas été fournie (à couvrir dans PROV-4C-V).

### 6.5 Vérification finale — version 4 et plus aucun pending

```powershell
py .\PROV_4C6_verify_keycloak_vault_current.py --lab-dir . --client-id "sixpay-m2m-prov4c6-lab-01" --partner-identifier "TRESOR-INS-2026"
```

```text
[OK] AppRole authentication
[OK] Vault current credential is present (redacted)
[OK] Vault current credential authenticates at Keycloak
[OK] Invalid credential rejected by Keycloak
[PASS] VAULT-3 credential equality proven; no rotation performed; no secret output
```

Une commande locale Python `py -c` de lecture Vault (AppRole, GET KV v2) a vérifié sans exposer les valeurs :

```text
KV version: 4
Current present: True
Pending empty: True
Pending correlation empty: True
```

La commande complète, très longue, reste dans l'historique de l'échange ; plutôt que de la recopier et de risquer de divulguer un token par une modification hasardeuse, conserver ces quatre lignes comme preuve. Le script de vérification du secret courant et la lecture des métadonnées suffisent à reproduire le contrôle.

### 6.6 Retour au mode MVP : démarrage sans rotation

Configuration IntelliJ remise à `SIXPAY_ADMINISTRATION_M2M_ROTATION_ENABLED=false`, backend redémarré. Commande réussie :

```powershell
Invoke-RestMethod http://127.0.0.1:8080/actuator/health
```

Résultat : `{liveness, readiness} UP`.

Lecture `http://127.0.0.1:8080/v3/api-docs` et recherche du préfixe `*/m2m-lifecycle/rotations*` : `[PASS] Endpoint de rotation absent`.

Une première requête HTTP `POST /.../rotations` avec une ancienne session a retourné **401** : **non concluant** pour la présence ou absence de route. Après une reconnexion LOCAL ADMIN et CSRF valide (`[PASS] Session ADMIN et CSRF valides`), la même requête avec corps `{}` a retourné **404** : `[PASS] Endpoint HTTP absent`. Cette distinction est essentielle : un `401`/`403` n'est pas une preuve d'absence du contrôleur.

**Limite :** le serveur Vault était encore démarré lors du test `health UP`. L'absence de dépendance au démarrage avec **Vault réellement arrêté** n'est pas attestée par les sorties présentées ; tester séparément dans PROV-4C-V, en conservant les données du laboratoire si nécessaire.

## 7. Commandes d'exploitation de référence (lecture seule et contrôle)

```powershell
# Exécuter depuis infrastructure/sixpay-vault
cd D:\SIXGEN_SOLUTIONS\projects\sixpay-connect\infrastructure\sixpay-vault

# État des conteneurs ; ne modifie rien
docker compose ps

# Santé SIXPAY
Invoke-RestMethod http://127.0.0.1:8080/actuator/health

# Éligibilité du client Keycloak, lecture seule
py .\PROV_4C6_keycloak_rotation_eligibility.py --keycloak-dir "D:\SIXGEN_SOLUTIONS\projects\sixpay-connect\infrastructure\docker\m2m-keycloak" --client-id "sixpay-m2m-prov4c6-lab-01"

# Concordance du secret COURANT (attendu sans pending, après finalisation)
py .\PROV_4C6_verify_keycloak_vault_current.py --lab-dir . --client-id "sixpay-m2m-prov4c6-lab-01" --partner-identifier "TRESOR-INS-2026"
```

`PROV_4C6_verify_overlap_and_attest.py --verify` est réservé à une **opération `OVERLAP_CONFIRMED` encore en attente** ; ne pas l'utiliser après `COMPLETED` car le pending doit être vide. Les actions `bootstrap --seed-current`, `reconcile --apply`, `rotations`, `--attest` et `finalizations` sont des **mutations, pas des sondes répétables**.

**Attention à `partenaire.ps1` :** pendant les sessions terminal, le fichier a été réécrit plusieurs fois avec des tâches distinctes et lancé par `. .\partenaire.ps1` (dot-source). Sur le SHA GitHub sélectionné, sa version commitée ne contient **que le test d'absence d'endpoint HTTP** ; elle ne contient plus le login, le provisionnement, l'activation, la rotation ni la finalisation. Pour ces opérations, utiliser les requêtes explicites et les contrats actuels, jamais supposer la présence des anciennes fonctions du script.

## 8. Matrice d'acceptation / portée de la preuve

| Critère | Preuve disponible | Statut |
|---|---|---|
| Adaptateur concret, configuration conditionnelle | Code GitHub sur SHA sélectionné | **Code vérifié** |
| KV v2 et séparation AppRole/admin | Politiques + bootstrap ; authentifications positives + attestation | **Parcours local validé** |
| Rotation réelle Keycloak/Vault | `OVERLAP_CONFIRMED`, preuve ancienne/nouvelle authentification, KV v3 | **Validé local** |
| Adoption nécessaire à la finalisation | Script d'attestation distinct + finalisation `COMPLETED` | **Parcours nominal validé** ; rejet de finalisation sans attestation non reproduit |
| Promotion atomique du nouveau credential | Code CAS + `COMPLETED`, KV v4/current valide/pending vide | **Validé local** |
| `enabled=false`, endpoint absent | OpenAPI absent et HTTP 404 authentifié | **Validé local** |
| `enabled=false`, application sans Vault | `health UP` après désactivation mais Vault encore présent | **Partiel : tester sans serveur Vault** |
| Refus 403 (principal non ADMIN / politiques Vault) | Règles inspectées, preuve de permissions annoncée | **À consolider en PROV-4C-V** |
| Concurrence, CAS concurrent, issues provider inconnues, recovery | Code et exigences inspectés ; pas de rapport complet de tests réels | **À exécuter / recueillir** |
| Ancien secret refusé après finalisation | Sémantique du service et résultat `COMPLETED`, pas de test indépendant négatif | **À confirmer** |
| Payment scopes, ownership effectif, JWT révoqué, mTLS, audit PostgreSQL | Non démontré dans les journaux fournis | **À couvrir en PROV-4C-V** |
| Maven, frontend, baseline et pipelines GitHub Actions | Aucune preuve d'exécution attachée à cet échange | **Non exécutés dans ce rapport** |

## 9. Risques, corrections documentaires, décisions

1. **Ne pas mettre Vault en production MVP.** Le conteneur de laboratoire `server -dev` est sans TLS ni persistance ; il ne constitue pas une architecture de coffre exploitable.
2. **Réconcilier la documentation** « non validée dynamiquement » avec les preuves du laboratoire, sans transformer l'essai en GO production.
3. **Réévaluer le contrat** qui indique encore « vault provider not yet selected » : vrai lors de PROV-4C.5, inexact pour le laboratoire PROV-4C.6 ; changement de contrat/registre soumis à approbation.
4. **Traiter les issues incertaines manuellement.** Aucun retry aveugle sur opérations Keycloak/Vault POST/DELETE, surtout après timeout, erreur 502/503 ou état durable intermédiaire.
5. **Ne pas regénérer les secrets** du client déjà `COMPLETED`, ne pas `--seed-current` sur document existant ; ne pas réexécuter `--attest` sur une corrélation utilisée (CAS=0).
6. **Conserver les preuves sensibles hors Git et hors chat** ; joindre uniquement sorties assainies, versions, états et IDs de corrélation.
7. **Critère de production non satisfait :** les validations transverses mTLS, JWT/Payment, non-régression, IAM, logs, interruptions et CI restent dues.

## 10. Documents et chemins utilisés

- `documentation/architecture/security/prov-4c6-local-vault-rotation.md` ;
- `documentation/contracts/CONTRACT_REGISTRY.yaml` ;
- `documentation/contracts/internal/partner-m2m-secret-rotation-administration-api-v1.yaml` ;
- `backend/administration/.../infrastructure/vault/HashicorpVaultM2mRotationAdapter.java` et `HashicorpVaultM2mRotationConfiguration.java` ;
- `backend/administration/.../api/PartnerM2mSecretRotationController.java` ;
- `infrastructure/sixpay-vault/` : `README.md`, `docker-compose.yml`, `bootstrap_vault.py`, `policies/*.hcl`, scripts `PROV_4C6_*.py`, `partenaire.ps1` ;
- `backend/bootstrap/src/main/resources/application-standalone.yml` ;
- journaux PowerShell transmis dans cette conversation (preuves dynamiques).

**État final documenté :** `COMPLETED`, KV v2 version 4, current valide, pending vide, flag local remis à false, backend UP, endpoint non exposé. Les conteneurs Vault/Keycloak locaux ne sont pas déclarés arrêtés. Aucune modification Git/PR/déploiement réalisée dans ce travail documentaire.
