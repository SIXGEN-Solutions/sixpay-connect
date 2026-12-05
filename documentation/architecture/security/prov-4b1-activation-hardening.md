# PROV-4B.1 — Hardening local de l'activation M2M

**Révision de départ :** `a263413605166326524da3343af6973b1bf29a2d`.
**Périmètre :** activation interne locale déjà approuvée ; aucun nouvel endpoint,
secret, scope Payment, permission ou déploiement.

## Exclusivité et preuve

- La transition SQL avec précondition (`status attendu`) est le point de claim atomique.
- `STARTED -> REMOTE_IN_FLIGHT` est commitée avant tout PUT Keycloak.
- `REMOTE_CONFIRMED -> SECURITY_IN_FLIGHT` est commitée avant la mutation Security.
- Un concurrent qui perd le CAS échoue sans appeler le fournisseur.
- `REMOTE_IN_FLIGHT` et `SECURITY_IN_FLIGHT` **ne sont pas automatiquement repris** :
  un worker peut toujours être actif ; l'expiration d'un délai ne suffit pas à
  prouver qu'une requête Keycloak s'est terminée.
- `UNKNOWN` autorise seulement la lecture de Keycloak avant passage vers
  `REMOTE_CONFIRMED` si la preuve distante est positive. Aucune réémission
  aveugle de `enable`.
- `COMPLETED` est retourné seulement après lecture de confirmation Keycloak,
  Security et Partner. La preuve des scopes/mTLS et des JWT préexistants reste
  un gate d'intégration distinct.

## Incident et reprise après crash

1. Isoler le `client_id` concerné ; désactiver toute relance concurrente.
2. Vérifier qu'aucune exécution ancienne n'est encore active (application, réseau,
   provider). Ne pas se fonder uniquement sur `updated_at`.
3. Examiner l'état de l'opération et les lectures autoritatives Keycloak et
   Security, puis les audits. Ne pas déduire le résultat du seul statut SQL.
4. Si `REMOTE_IN_FLIGHT` ou `SECURITY_IN_FLIGHT` demeure après crash :
   **intervention opérateur obligatoire**. Aucune commande SQL de reprise
   générique n'est fournie, car une mutation incertaine doit être analysée.
5. Si `UNKNOWN`, l'API existante ne peut progresser que si Keycloak est confirmé
   `enabled=true`. Sinon, arrêt conservateur et décision humaine.
6. Un `Security.enabled=true` éventuel impose une vérification d'accès Payment
   et de l'audit avant toute clôture d'incident.

## Tests exigés avant release

- Tests unitaires ciblés sur les CAS perdus, les deux états in-flight,
  la corrélation conflictuelle et la réconciliation en lecture seule.
- PostgreSQL réel : transactions REQUIRES_NEW et deux appels simultanés.
- Crash entre claim / PUT / réponse / activation Security / audit / complétion.
- Keycloak réel ou simulé : 5xx, timeout, refus 403, client étranger et scope hérité.
- Payment : tous parcours avec JWT émis avant désactivation, plus contrôle mTLS.

**Limite actuelle :** le lot ferme les chevauchements courants mais ne réalise
pas de reprise autonome des opérations interrompues en plein vol. Cette
reprise demande un workflow opérateur distinct et approuvé. Ne pas déployer.
