# SIXPAY CONNECT — PROV-4C.2 : preuve de rotation Keycloak en laboratoire

## Livrable

`prov4c2_keycloak_lab_rotation.py` fournit un test **réel**, en Python standard,
contre l'instance Keycloak **jetable** de `infrastructure/docker/m2m-keycloak/`.
Les tests unitaires hors ligne sont dans `tests/test_prov4c2_keycloak_lab_rotation.py`.

Ce n'est **pas** une API SIXPAY ni un adaptateur coffre : le contrat physique de
rotation et le fournisseur de coffre n'ont pas été approuvés. Aucun code n'est
généré à partir du contrat candidat non approuvé. Pas de prod.

## Installation

Copier `prov4c2_keycloak_lab_rotation.py` dans
`infrastructure/docker/m2m-keycloak/` à côté de `.env` et `verify_token.py`.
Copier le test dans `infrastructure/docker/m2m-keycloak/tests/`.

Le script exige le `.env` local existant avec `SIXPAY_M2M_TEST_CLIENT_SECRET`,
`KC_BOOTSTRAP_ADMIN_USERNAME` et `KC_BOOTSTRAP_ADMIN_PASSWORD`, ou des variables
d'environnement équivalentes. Il n'imprime pas de secret/token.

## Commandes (depuis infrastructure/docker/m2m-keycloak/)

```bash
python -m unittest discover -s tests -p 'test_prov4c2_*.py' -v
# Contrôle sans mutation :
python prov4c2_keycloak_lab_rotation.py
# Après avoir activé la policy de rotation pour le client de laboratoire uniquement :
python prov4c2_keycloak_lab_rotation.py --execute --confirm-disposable-lab sixpay-m2m-local/sixpay-partner-test
# Sur un labo remis à zéro, pour prouver aussi l'invalidation explicite :
python prov4c2_keycloak_lab_rotation.py --execute --finalize --confirm-disposable-lab sixpay-m2m-local/sixpay-partner-test
```

**IMPORTANT :** la commande `--execute` génère un nouveau secret pour le client
jetable local, **une seule fois**. Après l'essai, le nouveau secret n'est pas
sauvegardé ; reconstruire la stack *jetable* après avoir conservé les seules
preuves non sensibles. Ne jamais lancer sur le Keycloak d'entreprise.

Le compte d'administration de laboratoire utilise l'authentification `admin-cli`
avec mot de passe uniquement parce qu'il s'agit d'un `start-dev` local ; cette
méthode est interdite pour le flux d'Administration de production.

## Critères de réussite

- client exact, confidentiel, enabled, avec scope restreint ;
- ancien secret utilisable avant mutation, mauvais secret refusé ;
- nouveau **et** ancien secret utilisables après rotation ;
- configuration/scopes inchangés ;
- avec `--finalize`, ancien refusé et nouveau accepté ;
- jamais de deuxième POST après résultat incertain ;
- aucune valeur de secret dans la sortie.

Si la double validité échoue, **le lot backend ne doit pas être activé** : il faut
revoir la *client policy* dans Keycloak et procéder à une décision IAM.

Le contrôle HTTP est limité au **loopback** ; la validation de la révocation de JWT
préexistant dans Payment, le gateway mTLS et l'intégration coffre sont des preuves
indépendantes et non couvertes par ce script.
