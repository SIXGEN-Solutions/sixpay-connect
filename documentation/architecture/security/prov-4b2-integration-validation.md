# PROV-4B.2 — Plan de validation locale, incidents et frontières Payment

**Base de travail :** `e146fee751b9197668ba3bd88b36c7099138db4c`.
**Statut :** plan et tests candidat, non preuve de validation. Aucun déploiement autorisé.

## Périmètre et preuve attendue

- `PartnerM2mActivationPostgreSqlIT` : Testcontainers PostgreSQL 16, vraies migrations Flyway
  (V702, V803, V804), transactions indépendantes, deux claims concurrents, lien Security,
  audit et résultat Keycloak simulé inconnu.
- `KeycloakM2mActivationHttpTest` : HTTP local simulé, propriété client,
  rejet scope élargi, 403, 503 après écriture, 503 sans écriture, aucun retry.
- Ces tests **ne constituent pas** une validation sur un vrai Keycloak et ne prouvent
  pas la terminaison mTLS ni le rejet end-to-end des JWT précédemment émis.

## Commandes ciblées (depuis `backend/`)

```powershell
mvn -pl administration -am test "-Dtest=KeycloakM2mActivationHttpTest" "-Dsurefire.failIfNoSpecifiedTests=false"
mvn -pl bootstrap -am -Pfull-tests verify "-Dit.test=PartnerM2mActivationPostgreSqlIT" "-Dsurefire.failIfNoSpecifiedTests=false" "-Dfailsafe.failIfNoSpecifiedTests=false"
```

La seconde commande active le profil Maven `full-tests` repéré dans `backend/pom.xml`.
Confirmer dans les rapports Failsafe que la classe a été réellement exécutée
avec Docker disponible ; un test ignoré ne constitue pas une preuve de succès.

## Keycloak réellement déployé — protocole manuel en laboratoire

1. Utiliser uniquement un realm de développement isolé avec des identités de test dédiées ;
   ne jamais utiliser le realm de production ou un client métier existant.
2. Vérifier la version Keycloak et les privilèges réellement attribués à l'admin.
   `manage-clients` ne fournit pas à lui seul une isolation forte des clients.
3. Provisionner le client désactivé par le workflow PROV-3C approuvé.
4. Vérifier par lecture Admin REST que le client a le marqueur de propriété attendu,
   `enabled=false`, `fullScopeAllowed=false` et les scopes effectivement autorisés ;
   vérifier aussi les scopes hérités et protocol mappers sur le realm réel.
5. Exécuter l'API d'activation PROV-4B dans l'environnement de test et vérifier par
   lectures séparées Keycloak et Security que les deux ressources sont actives,
   l'audit `M2M_LINK_ENABLED` existe et l'opération est `COMPLETED`.
6. Injecter 403, 5xx et coupure réseau dans un environnement sacrifiable ;
   confirmer que `UNKNOWN` ou `*_IN_FLIGHT` n'est jamais interprété comme succès
   et que la reprise n'effectue pas de PUT aveugle.
7. Simuler une interruption entre `REMOTE_IN_FLIGHT`, PUT, `REMOTE_CONFIRMED`,
   `SECURITY_IN_FLIGHT` et audit. Une interruption `*_IN_FLIGHT` nécessite une
   investigation opérateur ; ce lot **ne fournit pas** de reprise automatique.
8. Nettoyer seulement les ressources de test dédiées après conservation des preuves.

## Frontière Payment — preuve HTTP avec un JWT préexistant

Avant désactivation, conserver un JWT de test délivré à une identité autorisée
sans le copier dans des logs ou artefacts. Sur chaque parcours Payment M2M
explicitement couvert par les contrats actifs (initiation, consultation,
challenge lecture/vérification/renvoi), contrôler :

- token valide + association active + ownership correspondant : comportement autorisé
  selon les préconditions de chaque opération, et non nécessairement un succès métier ;
- même JWT encore valide après désactivation Security : accès refusé, aucune
  écriture métier, aucun appel bancaire ni événement de paiement ;
- client étranger / autre partenaire : refus d'accès et aucun impact objet ;
- token invalide, audience fausse, scope manquant : refus ;
- transport sans certificat mTLS requis au gateway : refus avant backend ;
- concurrence désactivation / requête : aucune transaction non autorisée après
  la transition de révocation confirmée.

Les codes HTTP exacts et les préconditions de chaque endpoint doivent venir des
contrats actifs. Ne pas inventer de payload de paiement, référence, banque, statut
ou permission. Noter le code réel, les traces de contrôle d'accès, les logs
sanitisés et le statut de chaque preuve.

## Risques ouverts / stop-ship

- Le filtre `M2mJwtAuthenticationFilter` authentifie un JWT `azp` sans interroger
  lui-même le lien actif Security. La preuve fail-closed est donc à obtenir
  **sur chaque parcours Payment** via les services en aval.
- `UNKNOWN` après un incident de phase Security doit être vérifié par lecture
  des deux ressources et de l'audit ; ne pas considérer Keycloak enabled comme
  preuve de complétion Security.
- Des tests HTTP simulés ne prouvent pas la représentation réelle Keycloak,
  les scopes hérités, TLS, mTLS ou la révocation des JWT.
- Toute validation impossible faute de Docker/Keycloak doit être enregistrée
  `BLOCKED_ENVIRONMENT`, et toute commande échouée `FAILED_REPOSITORY`.
- Production interdite sans validation IAM, audit, coffre, certificats, droits
  effectifs, et revue d'architecture.
