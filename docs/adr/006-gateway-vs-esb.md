# ADR 006 — API Gateway plutôt qu'ESB (Camel) comme point d'entrée

**Statut** — Acceptée et mise en œuvre en phase B.

## Contexte et problématique

Les clients ne doivent pas connaître l'adresse de chaque service, ni gérer l'authentification service par service. Il faut aussi une recherche multimodale qui interroge le rail, l'avion et l'autopartage, et qui réponde même si l'un d'eux tombe. Deux architectures de médiation sont possibles : une API Gateway ou un ESB.

## Options envisagées

Un ESB comme Apache Camel centralise routage, transformation de formats et orchestration dans un composant unique, avec des routes d'intégration. Il convient à un système où les participants ne peuvent pas être modifiés et parlent des protocoles hétérogènes. Une API Gateway est un point d'entrée mince : authentification, routage par préfixe, quelques agrégations, et aucune logique métier.

## Décision retenue

Une gateway Spring Boot (port 8088). Elle vérifie un jeton JWT signé HS256 sur toutes les routes sauf l'obtention du jeton et la santé, relaie `/v1/quotes`, `/v1/dossiers`, `/v1/notifications`, `/v1/offers`, `/v1/holds` et `/v1/sagas` vers le service qui possède le préfixe, et ajoute `X-User-Id` sans transmettre le jeton. `GET /v1/search` interroge les trois modes en parallèle, avec 3 secondes par fournisseur, et renvoie `200` avec `complete=false` et la liste des modes indisponibles quand un seul manque. `POST /v1/bookings` est validé puis relayé à l'orchestrateur.

## Justification

La traduction de protocoles est déjà faite par les bridges de la phase A (CORBA et SOAP vers REST, modèle canonique) : un ESB la ferait une seconde fois. L'orchestration appartient à la saga de la personne C, qui compense les étapes. Les gérer dans un ESB mélangerait routage et logique métier, et rendrait le comportement difficile à tester. La gateway reste un composant que les tests de la phase couvrent avec de faux services, sans bus ni moteur de routes.

## Conséquences positives et négatives

Les clients n'ont qu'une adresse et un jeton, et la panne d'un fournisseur n'empêche plus la recherche. En contrepartie, la gateway est un point de passage unique : si elle tombe, plus rien n'est accessible. Chaque nouvelle route demande une ligne de configuration et un redéploiement, alors qu'un ESB sait en général le faire dynamiquement.

## Limites

Le compte `demo`/`demo` et le secret HS256 partagé sont des valeurs de démonstration : en production, un fournisseur d'identité (OAuth 2) signerait les jetons avec une clé asymétrique. La gateway n'a ni réessai ni disjoncteur : un service lent coûte au plus son délai (10 secondes au maximum pour un relais), puis la gateway répond `504`. Les ports des services restent ouverts en démonstration, ce qui permet de la contourner.
