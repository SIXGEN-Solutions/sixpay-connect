# PROV-1A-HARDENING — Plan de validation

## Révision et périmètre

- Révision source vérifiée : `a73153ecccf9f0b232d6f9212acc0b126b915582`.
- Propriétaire métier de la liaison : `security`.
- Composition intermodules : `bootstrap`.
- Aucun nouveau contrat, endpoint, rôle, permission, table ou migration.
- `V700` et `V701` demeurent inchangées.

## Couverture introduite

- `PartnerMachineIdentityHardeningTest` : cas unitaires d'échec et précision de l'audit.
- `PartnerMachineIdentityHardeningIT` : PostgreSQL réel via Testcontainers, migrations de l'assemblage Bootstrap, création désactivée, idempotence, conflit, rejet durable, partenaire inactif, désactivation sans effet, concurrence et immutabilité des événements d'audit.

**Limites :** Le test unitaire d'échec d'audit vérifie la propagation d'exception, pas à lui seul le rollback transactionnel réel. Les tests PostgreSQL ci-dessus n'injectent pas encore de panne du repository d'audit pendant une mutation. Un scénario de rollback applicatif avec défaillance d'audit réellement injectée reste une exigence de clôture à confirmer par une validation dédiée. Les tests ne valident pas le parcours HTTP futur ni l'intégration Keycloak PROV-2.

## Commandes manuelles (non exécutées par ce livrable)

Depuis `backend/`, sous PowerShell :

```powershell
mvn -pl security -am "-Dtest=PartnerMachineIdentityHardeningTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -pl bootstrap -am -Pfull-tests "-Dit.test=PartnerMachineIdentityHardeningIT" "-Dfailsafe.failIfNoSpecifiedTests=false" verify
mvn -pl security -am test
mvn -pl bootstrap -am -Pfull-tests verify
mvn -Pfull-tests verify
```

Depuis la racine du repository, exécuter également les scripts de validation applicables conformément à `documentation/architecture/TESTS_AND_GATES.md`, et :

```powershell
git diff --check
git status --short
```

Le lancement du test d'intégration nécessite Docker opérationnel. `@Testcontainers(disabledWithoutDocker = true)` peut le **désactiver** si Docker est absent : vérifier impérativement le compteur de tests et l'absence de `skipped` avant de considérer sa preuve acquise.

## Statut

Tests **proposés uniquement**. Aucun résultat Maven, PostgreSQL, Docker ou CI n'est déclaré comme validé par ce document. Toute anomalie réelle révélée par ces tests demande une analyse ciblée et une autorisation avant correction de sécurité, schéma ou migration.
