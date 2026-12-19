# SIXPAY CONNECT — PROV-4C.6 — Vault local Docker Desktop

> **Laboratoire jetable, sans TLS, non utilisable en production.** Le conteneur
> écoute exclusivement sur `127.0.0.1:8200` de l'hôte. Le flag MVP reste `false`.

## Chemin et dépôt Git

Chemin d'installation par défaut : `D:\SIXGEN_SOLUTIONS\project\sixpay-connect\infrastructure\sixpay-vault`.
Ce répertoire se trouve **dans** le dépôt SIXPAY CONNECT. Les fichiers
non sensibles peuvent être versionnés après vérification locale ; les fichiers
`.env` et `.env.runtime` sont exclus par les règles `.gitignore` du dépôt et du
laboratoire. Ne jamais committer de tokens ni de secrets Keycloak.

## Préparation automatique (pas de création manuelle des fichiers)

Depuis un terminal PowerShell, dans ce dossier, exécuter :

```powershell
# Vérifier la configuration Docker sans démarrer les autres stacks
docker compose config --quiet
# Démarrer seulement Vault
docker compose up -d
docker compose ps
# Provisionner automatiquement KV-v2, politiques, AppRole et identité opérateur
py bootstrap_vault.py --dry-run
py bootstrap_vault.py --apply
```

`bootstrap_vault.py` n'utilise que Python standard et l'API HTTP Vault locale.
Il écrit `.env.runtime` avec `SIXPAY_VAULT_ROLE_ID`, `SIXPAY_VAULT_SECRET_ID`
et `SIXPAY_VAULT_ADOPTION_ADMIN_TOKEN` ; ce fichier est ignoré. **Ne l'affichez
pas dans les journaux, captures ni échanges.** L'AppRole SIXPAY ne peut pas
créer d'attestation et le token opérateur ne peut pas lire les credentials.
La procédure utilise le token root de dev uniquement pour l'initialisation et
le préprovisionnement local, jamais pour l'application SIXPAY.

Vault UI : `http://127.0.0.1:8200/ui`. Le labo est éphémère : tout redémarrage
perd les données et les identités ; relancer `py bootstrap_vault.py --apply`.
Ne pas utiliser de credentials réels. Ne pas utiliser ce Compose pour le MVP.

## Préparer le premier secret courant (test de laboratoire uniquement)

Créer d'abord un client Keycloak test dont le credential est connu et vérifié.
Puis exécuter, sans faire figurer le secret en argument shell ou dans le dépôt :

```powershell
py bootstrap_vault.py --seed-current --client-id machine-1 --partner-identifier P1
```

Le script demande le secret en saisie masquée et refuse un document KV existant
(CAS 0). La valeur doit réellement authentifier le client Keycloak correspondant.
Les identifiants de chemins sont encodés en base64url, comme dans l'adaptateur.

## Attestation administrateur

Quand le partenaire a **effectivement adopté** le nouveau credential et que
l'opérateur habilité l'a confirmé par sa procédure externe, enregistrer
l'attestation distincte (la procédure de distribution n'est pas décrite ici) :

```powershell
py bootstrap_vault.py --attest --client-id machine-1 --partner-identifier P1 --correlation-id corr-001 --adopted-by lab-admin
```

Cette commande utilise uniquement le token d'attestation, pas l'AppRole SIXPAY.
Elle n'autorise pas l'invention de preuves : l'opérateur certifie l'adoption.
L'écriture utilise `cas=0` pour refuser les attestations déjà présentes.

## Configuration SIXPAY — uniquement pendant la validation isolée

Dans l'environnement de lancement IntelliJ (pas dans Git) :

```properties
sixpay.administration.m2m-rotation.vault.address=http://127.0.0.1:8200
sixpay.administration.m2m-rotation.vault.mount=secret
sixpay.administration.m2m-rotation.vault.prefix=sixpay/m2m
sixpay.administration.m2m-rotation.vault.role-id=${SIXPAY_VAULT_ROLE_ID}
sixpay.administration.m2m-rotation.vault.secret-id=${SIXPAY_VAULT_SECRET_ID}
```

Les deux variables proviennent du fichier `.env.runtime`, à injecter
explicitement dans l'environnement local de SIXPAY. Le flag
`sixpay.administration.m2m-rotation.enabled` doit rester **false** hors
validation isolée, et ne passer à **true** que pour l'essai intégré avec
Keycloak/PostgreSQL. L'absence du coffre avec `false` ne doit pas empêcher le
backend de démarrer.

## Contrôles et limites

```powershell
docker compose ps
docker exec sixpay-m2m-vault vault status
docker compose down
```

Ne pas lancer `docker compose down -v` sur d'autres projets.
Ne jamais afficher les tokens `Vault`, les secrets Keycloak ni les documents
KV complets. L'installation ne prouve ni la rotation Keycloak, ni le mTLS,
ni la non-régression Payment : ces vérifications restent à exécuter dans
PROV-4C.6 / PROV-4C-V.
