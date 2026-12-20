# PROV-4C.6 — HashiCorp Vault KV v2 / AppRole — laboratoire uniquement

**Statut** : implémentation locale préparée ; non validée dynamiquement. **MVP** : `sixpay.administration.m2m-rotation.enabled=false` ; aucune dépendance Vault au démarrage.

## Périmètre et propriété

`administration` possède `HashicorpVaultM2mRotationAdapter` et l'interface existante `M2mRotationVaultPort`. `bootstrap` conserve l'assemblage de `PartnerM2mSecretRotationService`, conditionné au flag. Aucun endpoint SIXPAY, schéma PostgreSQL, migration ou contrat public n'est ajouté. L'administrateur distribue les secrets par une procédure externe non décrite ici.

## Paramètres du laboratoire (jamais de valeurs de secrets dans Git)

Configurer **uniquement** lorsque la rotation est délibérément activée dans un environnement de validation :

- `sixpay.administration.m2m-rotation.vault.address` : URI HTTPS de Vault, ou HTTP loopback en laboratoire uniquement ;
- `sixpay.administration.m2m-rotation.vault.mount` : chemin du moteur KV v2 (ex. `secret`) ;
- `sixpay.administration.m2m-rotation.vault.prefix` : préfixe de stockage dédié (ex. `sixpay/m2m`) ;
- `sixpay.administration.m2m-rotation.vault.role-id` : identifiant AppRole externalisé ;
- `sixpay.administration.m2m-rotation.vault.secret-id` : secret AppRole externalisé.

Ne pas activer le flag en production MVP. Les droits AppRole SIXPAY sont limités aux chemins de credentials ; il peut **lire** les attestations, mais **pas les créer ni les modifier**. L'écriture des attestations appartient exclusivement à un rôle administratif distinct, contrôlé et audité.

## Structure de données du laboratoire

Chaque client possède **un unique document KV v2** :

`<mount>/data/<prefix>/credentials/<base64url(partnerIdentifier)>/<base64url(clientId)>`

Le document contient `client_id`, `partner_identifier`, `current_secret`, `pending_secret` et `pending_correlation_id`. Les mises à jour de l'unique document utilisent `options.cas = metadata.version` ; l'échange de version lors de `promote` est atomique. Les identifiants sont encodés pour éviter toute injection de chemin. Le premier document, contenant le credential courant effectivement valide dans Keycloak, doit être **préprovisionné de façon approuvée** en laboratoire ; l'adaptateur ne fabrique pas le secret initial.

L'attestation du partenaire est stockée indépendamment :

`<mount>/data/<prefix>/adoptions/<base64url(partnerIdentifier)>/<base64url(clientId)>/<base64url(correlationId)>`

Champs exigés par l'adaptateur : `client_id`, `partner_identifier`, `correlation_id`, `adopted=true`, `adopted_by` non vide. **Seule une identité administrateur distincte** peut écrire l'attestation. L'opérateur atteste, sous sa responsabilité, de l'adoption réelle du nouveau secret par le partenaire. Une simple distribution ne constitue pas une adoption. Cette procédure opérationnelle reste hors périmètre.

## Sémantique

- `requireReady` : lecture authentifiée effective des credentials ; refuse un coffre indisponible ou un document absent.
- `current` : lit le credential courant, en mémoire seulement.
- `stage` : écrit le secret pending par KV v2 CAS ; refuse les rotations concurrentes.
- `pending` : retourne uniquement le pending de la corrélation attendue.
- `requireAdopted` : contrôle une attestation distincte, sur le bon triplet client/partenaire/corrélation.
- `promote` : vérifie l'attestation puis remplace, via un **seul** CAS, current par pending et efface le pending.

Aucun retry automatique des écritures après timeout ou réponse incertaine. L'orchestrateur existant laisse alors l'opération durable à examiner manuellement. La séquence de Keycloak exige la vérification de l'ancien et du nouveau credential avant finalisation et le rejet de l'ancien après invalidation.

## Vérifications à exécuter localement

1. `cd backend && mvn -pl administration -am -Dtest=HashicorpVaultM2mRotationAdapterTest -Dsurefire.failIfNoSpecifiedTests=false test`
2. `cd backend && mvn -pl administration,bootstrap -am test`
3. Réaliser un laboratoire Keycloak + Vault KV v2 + AppRole avec refus 403, CAS concurrent, coupure réseau, et attestation portée par un **rôle différent**.
4. Vérifier démarrage et absence d'endpoint rotation avec le flag `false` et Vault absent.
5. `cd backend && mvn verify`
6. `cd frontend && npm run verify:sixpay`
7. `py scripts/verify_baseline.py` (depuis la racine ; environnement et Docker selon les gates).

Ces commandes **n'ont pas été exécutées lors de la préparation**.

## Limites de validation / décision production

Le test HTTP JDK intégré simule Vault et démontre la séquence du client HTTP ; il ne constitue **pas** une preuve d'intégration avec Vault réel, AppRole réel, politique IAM réelle, Keycloak réel, mTLS ou PostgreSQL. Une validation distincte de la configuration IAM, du mode TLS et de la preuve d'adoption est nécessaire avant toute activation opérationnelle. **Aucun GO production n'est accordé par PROV-4C.6.**
