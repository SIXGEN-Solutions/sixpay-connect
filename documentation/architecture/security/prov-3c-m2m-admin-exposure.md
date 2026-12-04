# PROV-3C — Exposition administrative du provisionnement M2M (proposition)

Mode : implémentation locale uniquement **après approbation** du nouveau contrat
`partner-m2m-provisioning-administration-api-v1` et revue sécurité.

- Contrôleur Administration, `/internal/api/v1/administration/m2m-provisioning`, POST uniquement.
- `@PreAuthorize(hasRole('ADMIN'))` + vérification ADMIN dans l'application.
- L'entrée est limitée à `clientId`, `partnerIdentifier`, `correlationId`.
- Sortie : `clientId`, `partnerIdentifier`, `keycloakEnabled=false`,
  `machineAssociationEnabled=false` ; aucun secret, token, scope ou clé privée.
- Le contrôleur est désactivé par défaut, activé uniquement quand
  `sixpay.administration.keycloak.enabled=true`.
- Le port existant `PartnerM2mProvisioningUseCase` assure la logique. Bootstrap
  conserve uniquement le câblage. Aucune infrastructure Security importée.
- HTTP 200 : état confirmé disabled ; répétitions idempotentes sous les contrôles existants.
- Erreurs opaques : 400/401/403/409/502/503. Un échec de confirmation
  ne constitue **pas** un rollback de Keycloak.
- La surface REST ne garantit pas l'idempotence durable inter-systèmes.
- Pas d'activation, de délivrance de secret, de nouvelles permissions Payment,
  de migrations ou de commandes de réconciliation planifiées.
- Pas de frontend Angular dans cet incrément : revue du contrat et de la
  surface API d'abord ; intégration UI soumise à une décision distincte.
- Vérifier les routes et la chaîne Spring Security effective avant déploiement.
