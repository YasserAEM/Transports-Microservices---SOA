# Passation de la phase B

Cette phase livre les microservices, le bus d'événements et la gateway. Il reste l'orchestrateur de saga, qui est le travail de la **personne C**. Le point d'entrée commun est la gateway (`http://localhost:8088`) et le contrat [saga-v1.yaml](api/saga-v1.yaml). Le [README](../README.md) donne le démarrage et la recette ; [rapport-phase-b.md](rapport-phase-b.md) et les ADR [004](adr/004-base-par-service.md), [005](adr/005-rabbitmq-vs-kafka.md), [006](adr/006-gateway-vs-esb.md) expliquent les choix.

## Ce qui existe

| Service | Port hôte | Adresse dans le réseau Docker | Rôle |
|---|---|---|---|
| gateway | 8088 | `http://gateway:8080` | JWT, relais, recherche agrégée, entrée des réservations |
| carsharing-service | 8084 | `http://carsharing-service:8080` | Provider v1, mode `CAR` |
| pricing-service | 8085 | `http://pricing-service:8080` | Devis |
| booking-service | 8086 | `http://booking-service:8080` | Dossier de la saga, publie `BookingConfirmed` et `BookingCompensated` |
| notification-service | 8087 | `http://notification-service:8080` | Notifications à partir des événements |
| rabbitmq | 5672 et 15672 (ouverts seulement sur la machine locale) | `rabbitmq:5672` | Exchange `mobility.events`, utilisateur `mobility`, mot de passe `mobility` |
| rail-bridge, air-bridge | 8082, 8083 | `http://rail-bridge:8080`, `http://air-bridge:8080` | Provider v1 pour le rail et l'air (phase A) |
| jaeger | 16686 | `http://jaeger:4318` (OTLP) | Traces |
| **orchestrator** | **8089 (réservé)** | **`http://orchestrator:8080`** | **À écrire par C** |

Les ports hôte 1050, 8081 à 8088 et 16686 sont pris. Chaque service a son README (`services/*/README.md`, `gateway/README.md`) et sa base H2 dans un volume propre.

## Ce que le client voit (gateway)

| Requête | Résultat |
|---|---|
| `POST /v1/auth/token` `{"username":"demo","password":"demo"}` | JWT valable 15 minutes |
| `GET /v1/search?origin=&destination=&date=[&modes=]` | offres des trois modes, `complete=false` et `unavailableModes` si un fournisseur manque |
| `POST /v1/bookings` | corps `{"offerIds":[…],"passengers":[{"firstName","lastName"}]}` et en-tête `Idempotency-Key` obligatoire, relayé à `POST /v1/sagas` de l'orchestrateur |
| `GET /v1/sagas/{id}` | relayé à l'orchestrateur |
| `/v1/quotes`, `/v1/dossiers`, `/v1/notifications`, `/v1/offers`, `/v1/holds` | relayés aux services correspondants |

Toute route `/v1/**` exige `Authorization: Bearer <jwt>`, sauf `/v1/auth/token` et `/v1/health`. La gateway ajoute `X-User-Id` et ne transmet pas le jeton. Elle répond `502` si un service est injoignable et `504` s'il est trop lent. Tant que l'orchestrateur n'existe pas, `POST /v1/bookings` répond donc `502` : c'est le comportement attendu.

## Ce que l'orchestrateur doit appeler

Toutes les adresses sont celles du réseau Docker. La quantité de chaque hold est le nombre de passagers.

| Étape | Appel |
|---|---|
| Devis | `POST http://pricing-service:8080/v1/quotes` avec `{"offers":[{"offerId","mode","priceMinor","quantity"}]}` (frais par ligne, remise multimodale de 5 % dès deux modes) |
| Hold | `POST /v1/holds` `{"offerId","quantity"}` avec `Idempotency-Key`, sur `rail-bridge`, `air-bridge` ou `carsharing-service` selon le mode |
| Confirm | `POST /v1/holds/{holdId}/confirm` sur le même fournisseur |
| Compensation | `POST /v1/bookings/{reference}/cancel` (holdId avant confirm, bookingRef après), idempotent, 204 |
| Dossier | `POST http://booking-service:8080/v1/dossiers` avec `{"sagaId","status","totalMinor","lines":[{"mode","holdId","bookingRef"}]}`, `status` valant `CONFIRMED` ou `CANCELLED` ; `201` à la création, `200` au rejeu, `409 IDEMPOTENCY_CONFLICT` si la même saga revient avec un autre contenu |

Les codes d'erreur des fournisseurs et les politiques de reprise sont dans [phase-a-handover.md](phase-a-handover.md) et [03-semantique-saga.md](03-semantique-saga.md). Un `OUTCOME_UNCERTAIN` ne se compense pas à l'aveugle.

## Événements

Exchange `mobility.events` (type `topic`). Le module [`integration/events`](../integration/events/README.md) fournit les records Java et le convertisseur JSON ; chaque événement porte `eventId`, `sagaId`, `traceId`, `timestamp`.

| Événement | Clé de routage | Publié par |
|---|---|---|
| `SagaStarted` | `saga.started` | orchestrateur |
| `StepCompleted`, `StepFailed` | `saga.step.completed`, `saga.step.failed` | orchestrateur |
| `BookingConfirmed`, `BookingCompensated` | `booking.confirmed`, `booking.compensated` | booking-service, à la création du dossier |

L'orchestrateur ne publie **pas** `BookingConfirmed` ni `BookingCompensated` : ils sortent du booking-service, par une outbox écrite dans la même transaction que le dossier. Pour ne rien perdre quand RabbitMQ est arrêté, l'orchestrateur peut reprendre le même patron (`Outbox`, `OutboxRelay` dans `services/booking-service`). Le notification-service dédoublonne par `eventId` : un événement livré deux fois ne produit qu'une notification.

## Point à trancher avant de coder

Le contrat d'entrée ne transmet que des `offerIds`. Or le devis a besoin du prix de chaque offre, et aucun fournisseur ne permet de relire une offre à partir de son identifiant seul (la recherche exige origine, destination et date). Deux solutions :

1. **Compléter le contrat** : la gateway retrouve les offres qu'elle a renvoyées à la recherche (mémoire de quelques minutes) et les transmet à l'orchestrateur avec leur prix. Le client ne fournit jamais un prix. C'est la solution recommandée ; B la fait dans la gateway dès que C confirme la forme du corps.
2. **Faire accompagner la réservation d'un contexte de recherche** (origine, destination, date par offre) et laisser l'orchestrateur refaire les recherches.

À décider ensemble avant que C n'écrive le premier appel au pricing.

## Brancher l'orchestrateur

1. Créer le module (par exemple `orchestrator/`), l'ajouter au `<modules>` du `pom.xml` racine, puis le POM du module aux `COPY` et au `.dockerignore` de **chaque** Dockerfile (même règle qu'en phase A : Maven lit tous les POM déclarés). Le gateway et le notification-service montrent le modèle.
2. Ajouter au `docker-compose.yml` le service `orchestrator` : nom `orchestrator`, port conteneur 8080, port hôte 8089, `<<: *otel` et `OTEL_SERVICE_NAME: orchestrator`, un volume propre, `SPRING_RABBITMQ_HOST: rabbitmq` et `depends_on` sur `rabbitmq` en `service_healthy`.
3. Implémenter `POST /v1/sagas` et `GET /v1/sagas/{id}` selon [saga-v1.yaml](api/saga-v1.yaml). Rejouer la même `Idempotency-Key` renvoie la même saga.
4. Démarrer : `docker compose up --build -d`, puis `EXPECTED_VALID=202 bash demo/booking-relay-demo.sh`. La gateway n'a rien à changer, son adresse `GATEWAY_UPSTREAMS_ORCHESTRATOR` pointe déjà sur `http://orchestrator:8080`.

## Recette de la phase B sur un clone neuf

```bash
mvn -B clean verify
docker compose up --build -d
sleep 90
docker compose ps
bash demo/verify-phase-b.sh
```

`verify-phase-b.sh` doit finir par `PHASE B OK` (jeton, recherche des trois modes, réservation relayée, notification non dupliquée, traçage). Les bridges mettent environ 20 secondes à répondre après le démarrage. Les démonstrations isolées sont dans `demo/` : `gateway-demo.sh`, `search-demo.sh`, `booking-relay-demo.sh`, `publish-test-event.sh`, `trace-demo.sh`.

Tests : 9 (carsharing), 9 (pricing), 13 (booking), 7 (notification), 24 (gateway) et 6 (events), tous lancés par `mvn clean verify`.

## Limites connues

- Le compte `demo` / `demo` et le secret JWT de démonstration sont des valeurs de développement ; le secret se change avec `GATEWAY_AUTH_SECRET` (32 caractères au minimum).
- Bases H2 en fichier, une par service : suffisant pour la démonstration, pas pour une charge réelle.
- La gateway est une seule instance ; ses mémoires locales ne sont pas partagées.
- Aucun trajet de démonstration n'a les trois modes à la fois : Casablanca→Rabat donne rail et voiture, Casablanca→Paris donne l'avion.
- `OUTCOME_UNCERTAIN` des bridges demande un rapprochement manuel : il n'existe pas de consultation par clé chez les partenaires.
