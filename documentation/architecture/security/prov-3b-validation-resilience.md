# PROV-3B — Validation de resilience du provisionnement M2M

Reference GitHub: `feat/repository-baseline-consolidation-cucumber` at
`1d0967a4e8c5a45b6a3f8e9f368a1fe37238d964`.

## Perimetre
Increment **test-only** : aucune migration, aucun endpoint, aucune permission,
aucune modification de contrat ni changement de logique de production.

Les responsabilites existantes sont conservees :
- Administration : orchestration et adaptateur HTTP Keycloak.
- Security : association machine–partenaire, autorisation ADMIN et audit.
- Bootstrap : composition uniquement.
- Keycloak : systeme de reference pour les clients OAuth2.

## Preuves automatisables fournies
- `KeycloakM2mClientAdministrationHttpTest` utilise un serveur HTTP local JDK
  pour exercer le vrai adaptateur RestClient ; **ce n'est pas un vrai Keycloak**.
- Cas : creation desactivee, client gere existant, conflit client etranger,
  statut 401/403, reconciliation 409/503, absence de POST aveugle,
  desactivation d'un client gere, refus d'un client non gere.
- `PartnerM2mProvisioningRecoveryTest` utilise des mocks Java pour valider la
  reexecution apres echec partiel, l'idempotence logique et le conflit Partner.
  **Ce n'est pas une preuve PostgreSQL**.

## Validation manuelle distincte avec vraies dependances
Executer uniquement dans les environnements jetables approuves :
1. Keycloak 26.8.1 en realm de test dedie, compte admin isole, secrets hors Git.
2. PostgreSQL jetable avec migrations existantes et audit Security.
3. Invocation de l'usage interne `PartnerM2mProvisioningUseCase` par un harness
   de test autorise ; aucune API publique PROV-3B n'est ajoutee.
4. Confirmer `clientId == JWT.azp == machineSubject`, les deux entites disabled,
   et la correspondance stricte du `partnerIdentifier`.
5. Reexecuter la commande : aucun doublon provider/DB, aucun changement Partner.
6. Simuler l'echec d'audit apres creation Keycloak : etat provider disabled,
   association absente, reprise par lecture sans blind POST.
7. Verifier les scopes et mappers herites, l'isolement inter-realm, les refus
   des non-admins et l'absence d'activation Payment.
8. Verifier journaux et audits sans jeton ni secret.

## Hors scope et decisions restantes
Le job de reconciliation durable, la persistance de checkpoints, les nouveaux
contrats, la rotation de secrets et l'activation restent a approuver.
Le marqueur Keycloak n'est pas une preuve cryptographique d'appartenance.
Le droit `manage-clients` dans un realm exige une acceptation IAM distincte.

## Gates a executer localement
Depuis `backend` :
```
mvn -pl administration -am "-Dtest=KeycloakM2mClientAdministrationHttpTest,PartnerM2mProvisioningRecoveryTest" "-Dsurefire.failIfNoSpecifiedTests=false" test
mvn -pl administration,bootstrap -am test
mvn verify
```
Depuis la racine :
```
py scripts/verify_repository_hygiene.py
py scripts/verify_documentation_contract_references.py
py scripts/verify_baseline.py
git diff --check
git status --short
```
Aucun gate ou test n'est execute par le script.
