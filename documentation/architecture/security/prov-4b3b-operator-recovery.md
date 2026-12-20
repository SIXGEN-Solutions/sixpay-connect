# PROV-4B.3B — Reprise opérateur sous maintenance (implémentation locale)

Ce mécanisme NE vaut PAS autorisation de production. Le statut reste NO-GO tant que les
preuves E01–E12 et les approbations IAM / Payment / mTLS n'ont pas été établies.

## Précondition indispensable

Un administrateur vérifie et consigne hors du repository que **toutes** les anciennes instances
SIXPAY (y compris jobs/retries) sont arrêtées et ne peuvent plus écrire dans Keycloak/Security.
Ensuite seulement, une instance dédiée est démarrée avec
`sixpay.administration.m2m-recovery.maintenance-enabled=true` et ingress interne isolé.
Le `priorWorkersStopped=true` est une attestation opérateur, **pas** une preuve technique.
L'instance de maintenance interdit l'endpoint d'activation classique, mais le contrôle de
l'absence d'autres instances et la protection des autres mutations restent opérationnels.
Sans arrêt réellement établi de tous les writers, NE PAS UTILISER ce mécanisme.

## Périmètre volontairement restreint

`POST /internal/api/v1/administration/m2m-lifecycle/activations/reconciliations`
exige un humain ADMIN et un état original exact `UNKNOWN`, `REMOTE_IN_FLIGHT`
ou `SECURITY_IN_FLIGHT`.

1. Contrôle client, partenaire, corrélation, état attendu et partenaire actif.
2. Claim PostgreSQL durable CAS : `expectedStatus -> RECOVERY_IN_FLIGHT`, avec
   identifiant de l'opérateur et horodatage persistés.
3. Lectures indépendantes Keycloak (enabled), Security (association enabled),
   puis audit Security `M2M_LINK_ENABLED` pour le sujet/partner/correlation/actor
   et absence de désactivation ultérieure connue.
4. Si toutes les preuves sont positives, CAS `RECOVERY_IN_FLIGHT -> COMPLETED`.
5. Si une preuve manque ou si une lecture échoue, opération bloquée en
   `RECOVERY_IN_FLIGHT` pour investigation manuelle. **Pas de remise à zéro automatique**.

La reprise ne crée ni credentials ni scopes, n'effectue aucun PUT Keycloak et ne
réactive pas l'association Security. Les ressources divergentes exigent une autre
procédure humaine autorisée : ce mécanisme ne les répare pas.

## Limites et validation

L'exclusivité CAS sérialise les récupérations, mais ne peut pas interrompre
un ancien thread qui écrirait déjà dans un fournisseur externe. La quiescence
reste une obligation opérationnelle vérifiée avant démarrage du mode maintenance.
Vérifier test unitaires, PostgreSQL/Flyway V805, puis Keycloak réel, JWT Payment et mTLS.
Ne pas confondre la réussite d'un test Mockito avec une preuve de maintenance réelle.
La procédure de déblocage d'un `RECOVERY_IN_FLIGHT` interrompu nécessite
une approbation distincte, sans UPDATE SQL improvisé.
