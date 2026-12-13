# SIXPAY CONNECT — KCI-04G-FOLLOWUP-01

Date : 2026-12-13. Référence de qualification : `0751887a09b50da384285b9a8e3a80a42f2a9f8b`, branche `feat/repository-baseline-consolidation-cucumber`.

Décision : poursuivre G.5 sans répéter les deux Apply idempotents ni le Verify final de G.4 (tous exit 0, zéro écriture administrative). G.4 est fonctionnellement validé avec réserve documentaire. Cette décision de séquencement ne dispense pas des exigences de clôture.

| ID | Travail restant | Critère de clôture |
|---|---|---|
| FOLLOWUP-01.1 | Continuité indépendante du secret entre exécutions (exigée par IAM_BOOTSTRAP_KCI04.md) | Comparaison indépendante avant/après, aucun secret journalisé ; méthode à définir sans mutation de la base active. |
| FOLLOWUP-01.2 | Restaurabilité PostgreSQL | Restauration dans une instance isolée et contrôles de lecture ; aucune restauration sur la base active. |
| FOLLOWUP-01.3 | Installation vierge en une seule exécution | Apply intégré complet, VERIFIED, exit 0, sans reprise. |
| FOLLOWUP-01.4 | Performances RHEL | Mesures sur environnement cible ; latence IPv6/IPv4 Windows documentée ; aucun HF02 décidé. |
| FOLLOWUP-01.5 | HTTP 401 initial | Investigation si reproductible ; cause initiale non démontrée. |

Preuves disponibles : Apply 1 et 2 : 947 appels chacun, 43 acquisitions de token, zéro écriture tentée/confirmée ; Verify final : 303 appels, 14 acquisitions, zéro écriture. UUID complets comparés pour Apply 1 ; sorties UUID des deux dernières exécutions non communiquées. Sauvegarde de référence : `keycloakdb-kci04g-fully-installed-baseline-20261213-133914.dump` (261264 octets). Vérification d'archive réussie, restauration non exécutée.

Source : `infrastructure/docker/m2m-keycloak/IAM_BOOTSTRAP_KCI04.md` à la révision indiquée. Aucun GO production. Ce document de suivi est proposé hors repository, sans commit ni push.

## Update at G.7 (2026-12-13)

G.5 NEG-09 subsequently confirmed all eight business IAM UUIDs and master UUID against the reference, plus OAuth policies (exit 0, zero writes). G.6 persistence succeeded with volume preserved and integrated Verify exit 0, but printed UUID lines were not provided. Recover those lines from existing logs if available; no redundant full Verify.

| ID | Additional evidence / open work | Acceptance / scheduling |
|---|---|---|
| FOLLOWUP-01.6 | Missing G.6 printed UUID lines; G.4 dry-run and G.5 NEG-06/07 reasons not supplied; G.3 recovery exit codes not supplied | Recover existing evidence if available. Record missing evidence if unavailable; no repeat solely for traceability unless mandatory gate owner requires it. |
| FOLLOWUP-01.7 | KCI04A matrix includes preservation of revoked client and H2/PG/HTTPS; G.5 disabled-client refusal shown by mocks, not live revoked-client probe; G.6 PG/HTTPS proven, H2 not requalified in G campaign | Review earlier H2 evidence and qualify revoked managed client in an explicitly authorized isolated partner lifecycle campaign. Never reactivate historical revoked clients. |
| FOLLOWUP-01.8 | Remote TLS/mTLS, effective production admin privilege approval, credential ACLs and manual renewal/recovery, partner cryptographic JWT proof | KCI-05 for local partner runtime; KCI-06/07/08 for respective remote/operational gates; no production GO until applicable controls approved and proven. |

All original FOLLOWUP-01.1–01.5 remain open. Secret continuity is an explicit requirement of IAM_BOOTSTRAP_KCI04.md, not waived by deferral; plan independent evidence before claiming full acceptance, preferably reuse an existing securely retained pre-run credential if available. No secret readback in logs, no rotation just for comparison. Restore proof and one-shot installation must use separate disposable environments. Do not destroy the current qualified laboratory. See [report](KCI04G_QUALIFICATION_REPORT.md) and [handoff](KCI05_HANDOFF.md). Owners and exact due dates remain to be assigned by the project owner.
