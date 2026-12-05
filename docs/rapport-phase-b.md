# Rapport, phase B : microservices, gateway et événements

Cette partie du rapport décrit ce que la phase B a ajouté à la plateforme de mobilité : un service d'autopartage, un service de tarification, un service de dossiers, un service de notification, une gateway et un bus d'événements. L'orchestrateur de saga est le travail de la personne C ; le contrat qui le relie à la gateway est écrit dans [`docs/api/saga-v1.yaml`](api/saga-v1.yaml).

![Architecture de la phase B](img/phase-b/12-architecture-phase-b.png)

## 1. Architecture et choix

### Du bridge au microservice

La phase A a produit deux bridges qui rendent le rail (CORBA) et l'avion (SOAP) accessibles par le même contrat REST, [Provider v1](api/provider-v1.yaml), avec un modèle canonique (`Offer`) et un journal d'idempotence. La phase B garde ce contrat et l'étend dans trois directions : un troisième fournisseur, l'autopartage, qui l'implémente nativement ; des services qui n'ont pas de partenaire derrière eux (tarification, dossiers, notifications) ; et un point d'entrée unique devant le tout.

Le principe qui guide la découpe est qu'un service possède une responsabilité et ses données. Le carsharing gère véhicules et maintiens, le pricing calcule et mémorise des devis, le booking garde le dossier d'une saga, le notification transforme les événements de fin de réservation en messages. Aucun service n'appelle la base d'un autre ([ADR 004](adr/004-base-par-service.md)).

### Trois choix d'architecture

**Une base par service.** Chaque service a sa base H2 en fichier, dans son volume. Le prix est que la cohérence entre services n'est plus transactionnelle : elle repose sur l'idempotence, sur les événements et sur la compensation de la saga. C'est précisément l'écart entre une transaction ACID et une saga que le sujet demande de montrer. H2 reste un choix de démonstration, pas de production.

**RabbitMQ pour les événements.** Le booking publie la confirmation ou l'annulation d'un dossier, le notification la consomme ([ADR 005](adr/005-rabbitmq-vs-kafka.md)). Le besoin est un routage simple et fiable entre peu de services, sans rejeu d'historique : une file durable avec une file des rejets le couvre, et un seul conteneur suffit.

**Une API Gateway plutôt qu'un ESB.** Les protocoles hétérogènes sont déjà traduits dans les bridges, et l'orchestration est dans la saga. La gateway se limite à l'authentification, au routage et à l'agrégation de la recherche ([ADR 006](adr/006-gateway-vs-esb.md)).

### Ce qui ne change pas

Les deux systèmes partenaires restent intacts, et chaque service est traçable : l'agent OpenTelemetry est dans les sept images Java, avec un nom de service distinct, et une recherche donne une seule trace qui traverse la gateway, les bridges et le carsharing. Le script `demo/trace-demo.sh` le vérifie.

## 2. Microservices et gateway

### Les quatre services

| Service | Port | Rôle | Particularité |
|---|---|---|---|
| carsharing-service | 8084 | Implémente Provider v1 pour le mode `CAR` : recherche, maintien, confirmation, annulation | Stock retiré de façon atomique, maintien expirant après 10 minutes, journal d'idempotence réutilisé des bridges |
| pricing-service | 8085 | Calcule un devis à partir des offres retenues | Sous-total, frais fixes par ligne (rail 800, air 1500, autopartage 500 centimes), remise de 5 % dès deux modes différents, devis figé et relisible |
| booking-service | 8086 | Garde le dossier d'une saga | Idempotence par `sagaId` : 201 à la création, 200 au rejeu, 409 si le contenu diffère ; événement écrit par patron outbox |
| notification-service | 8087 | Notifie la confirmation ou l'annulation | Dédoublonnage par `eventId`, file des rejets, relecture par `GET /v1/notifications` |

Tous répondent aux erreurs avec le même corps `{code, message}` et des statuts cohérents : 400 pour une demande invalide, 404 pour un objet inconnu, 409 pour un conflit d'idempotence ou de stock.

### La gateway

La gateway (port 8088) est le seul composant destiné aux clients. Elle fait quatre choses.

1. **Authentification.** `POST /v1/auth/token` délivre un JWT HS256 valable 15 minutes. Toutes les autres routes `/v1/**` l'exigent, sauf `GET /v1/health`. Un jeton manquant, expiré ou falsifié reçoit `401` et n'atteint jamais un service ; le jeton n'est pas transmis en aval, remplacé par l'en-tête `X-User-Id`.
2. **Relais par préfixe.** Une table associe `/v1/quotes`, `/v1/dossiers`, `/v1/notifications`, `/v1/offers`, `/v1/holds` et `/v1/sagas` au service qui les possède. Le statut et le corps du service reviennent tels quels. Un service injoignable donne `502`, un service lent `504` (délais configurés : 2 secondes de connexion, 10 de lecture).
3. **Recherche agrégée.** `GET /v1/search` interroge en parallèle le rail, l'avion et l'autopartage, avec 3 secondes par fournisseur. Les offres sont lues dans le modèle canonique, triées par départ puis par prix. Quand un fournisseur manque, la gateway répond `200` avec les autres offres, `complete=false` et la liste des modes indisponibles avec la raison ; elle ne répond `503` que si aucun mode demandé n'a répondu.
4. **Réservation.** `POST /v1/bookings` vérifie la demande (en-tête `Idempotency-Key` obligatoire, `offerIds` et `passengers` non vides) puis la relaie à `POST /v1/sagas` de l'orchestrateur, qui répond `202` avec un `sagaId`. Le suivi passe par `GET /v1/sagas/{id}`.

### Vérification

Chaque module a ses tests (avec de faux services pour la gateway). Le script `demo/verify-phase-b.sh` rejoue sur la pile démarrée les contrôles de bout en bout : santé, refus sans jeton, jeton, recherche (Casablanca–Rabat en rail et voiture, Casablanca–Paris en avion), relais de réservation, notification non dupliquée, configuration du traçage.

### Limites assumées

Le compte `demo`/`demo` et le secret partagé sont des valeurs de démonstration. La gateway est un point unique de passage et n'a ni réessai ni disjoncteur. Les ports des services restent publiés pour la démonstration. Enfin, tant que l'orchestrateur n'est pas dans le compose, une réservation valide répond `502`.

## 3. Bus d'événements

Le booking-service écrit chaque événement dans la table `outbox_events`, dans la même transaction que le dossier. Un relais le publie chaque seconde sur l'exchange `mobility.events` (topic, durable) puis le marque comme publié : si RabbitMQ est arrêté, le dossier est créé et l'événement attend. La garantie est « au moins une fois ».

Les événements (`SagaStarted`, `StepCompleted`, `StepFailed`, `BookingConfirmed`, `BookingCompensated`) partagent un format défini dans `integration/events`, avec un `eventId`, un `sagaId`, un `traceId` et un horodatage UTC. Le notification-service lie sa file `notification.events` avec la clé `booking.#`. Il écarte les doublons grâce à un index unique sur `eventId`, y compris quand deux livraisons arrivent en même temps. Un message invalide, ou en échec après trois essais, part dans `notification.events.dlq`.

Deux limites sont connues : un événement publié avant qu'une file soit liée est écarté par RabbitMQ, et l'ordre n'est garanti qu'au sein d'une file. `demo/publish-test-event.sh` publie deux fois le même événement et vérifie qu'une seule notification existe.
