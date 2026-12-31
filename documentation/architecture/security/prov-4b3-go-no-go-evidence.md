# PROV-4B.3 — Registre de preuves et décision GO / NO-GO

Révision cible : `3a81f8052fc641f2e3ae4fa2bd054f0676cc4c64` (mettre à jour uniquement
pour représenter la **révision effectivement validée**).
**Décision actuelle : NO-GO — toutes les preuves sont à fournir.**

## Mode d'emploi

Pour chaque contrôle, compléter l'état (`NOT_RUN`, `PASSED`, `FAILED` ou
`BLOCKED_ENVIRONMENT`), le SHA vérifié, la date, le responsable et une référence
de preuve conservée **hors du repository** si elle contient des informations sensibles.
Ne jamais coller de JWT, clé, client secret, certificat privé, identité bancaire ni données de paiement.
`PASSED` ne s'emploie qu'après une commande effectivement terminée avec code zéro et avec
confirmation que les tests exigés ont été réellement exécutés (aucun skip pertinent).
La décision GO exige aussi une approbation humaine de production qui **n'existe pas** actuellement.

| ID | Vérification requise | État | SHA/date | Responsable | Preuve non sensible |
|---|---|---|---|---|---|
| E01 | Backend CI sur le SHA cible | NOT_RUN | À renseigner | À définir | À fournir |
| E02 | PostgreSQL Testcontainers V702/V803/V804 (tests non ignorés) | NOT_RUN | À renseigner | À définir | À fournir |
| E03 | Concurrence/idempotence sous vraie transaction PostgreSQL | NOT_RUN | À renseigner | À définir | À fournir |
| E04 | Client Keycloak réel, propriété, fullScopeAllowed, scopes et mappers | NOT_RUN | À renseigner | IAM | À fournir |
| E05 | Keycloak réel : erreurs 403/5xx et issue réseau inconnue | NOT_RUN | À renseigner | IAM/SRE | À fournir |
| E06 | Crash et reprise contrôlée de REMOTE_IN_FLIGHT / SECURITY_IN_FLIGHT | NOT_RUN | À renseigner | SRE | À fournir |
| E07 | JWT préexistant après disable : refus de tous les parcours Payment M2M actifs | NOT_RUN | À renseigner | Security/Payment | À fournir |
| E08 | mTLS gateway : absence/invalidité de certificat refusée | NOT_RUN | À renseigner | Security/IAM | À fournir |
| E09 | Realm isolé et privilèges Keycloak (manage-clients) validés | NOT_RUN | À renseigner | IAM | À fournir |
| E10 | Coffre, cycle des secrets et audit sans fuite | NOT_RUN | À renseigner | IAM/SRE | À fournir |
| E11 | Approbation Architecture / contrat et revue des risques | NOT_RUN | À renseigner | Architecture | À fournir |
| E12 | Approbation métier, sécurité/IAM et exploitation pour la production | NOT_RUN | À renseigner | Décideurs | À fournir |

## Décision

- Décision : **NO-GO**.
- Date : non renseignée.
- Révision effectivement validée : non renseignée.
- Signataires autorisés : non renseignés.
- Écarts ouverts : tests réels Keycloak/Payment/mTLS, gestion des incidents et approbation production.
- Portée : aucun déploiement, activation de client réel ni permission additionnelle autorisé par ce document.

Une décision GO future exige une revue humaine explicite et des preuves couvrant **toutes**
les lignes E01–E12 ; elle ne doit pas être produite automatiquement par le script.
