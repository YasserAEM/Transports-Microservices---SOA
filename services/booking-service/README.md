# booking-service

Microservice « dossier de voyage » de la phase B. Il garde, pour chaque saga de réservation, le dossier qui
regroupe les lignes réservées (mode, `holdId`, `bookingRef`) et le prix total, dans sa propre base H2
(`/data/booking` dans le conteneur, port hôte 8086).

| Opération | Requête | Résultat |
|---|---|---|
| Créer un dossier | `POST /v1/dossiers` | 201 à la création, 200 si la même saga est rejouée |
| Relire un dossier | `GET /v1/dossiers/{dossierId}` | 200, ou 404 `NOT_FOUND` |
| Retrouver le dossier d'une saga | `GET /v1/dossiers?sagaId=...` | 200, ou 404 `NOT_FOUND` |

Corps de `POST /v1/dossiers` :

```json
{"sagaId":"saga-42","totalMinor":113950,
 "lines":[{"mode":"RAIL","holdId":"H-RAIL-1","bookingRef":"BR-RAIL-1"},
          {"mode":"CAR","holdId":"H-CAR-1"}]}
```

`status` est facultatif (`PENDING`, `CONFIRMED`, `CANCELLED`) et vaut `CONFIRMED` par défaut. `bookingRef` est
facultatif. Les montants sont en centimes MAD.

## Idempotence par `sagaId`

La colonne `saga_id` est unique : une saga ne produit jamais deux dossiers.

- même `sagaId`, même contenu : 200 et le même `dossierId` (c'est un rejeu) ;
- même `sagaId`, contenu différent (total, statut ou lignes) : 409 `IDEMPOTENCY_CONFLICT` ;
- deux requêtes identiques simultanées : la perdante rattrape la violation de la contrainte unique et renvoie le
  dossier de la gagnante.

## Événements publiés (patron outbox)

À la **création** d'un dossier, le service enregistre un événement dans la table `outbox_events`, dans la même
transaction que le dossier :

| Statut du dossier créé | Événement | Clé de routage |
|---|---|---|
| `CONFIRMED` | `BookingConfirmed` (`dossierId`, `totalMinor`) | `booking.confirmed` |
| `CANCELLED` | `BookingCompensated` (raison « Dossier annulé ») | `booking.compensated` |
| `PENDING` | aucun | |

Un rejeu (200) ou un conflit (409) ne produit aucun événement. Un relais (`OutboxRelay`) publie chaque seconde les
événements en attente sur l'exchange `mobility.events`, dans l'ordre, et les marque comme publiés. Si RabbitMQ est
arrêté, le dossier est quand même créé et l'événement attend en base : rien n'est perdu, et le relais renvoie ce qui
manque dès que le broker revient. Garantie « au moins une fois » : les consommateurs dédoublonnent par `eventId`.
Limite connue : si aucune file n'est encore liée à l'exchange quand un événement part, RabbitMQ l'écarte (les files
sont créées par les consommateurs au premier démarrage).

## Validation (400 `INVALID_REQUEST`)

`sagaId` absent, vide ou de plus de 64 caractères ; `totalMinor` absent, négatif ou décimal ; liste de lignes vide
ou de plus de 20 lignes ; ligne sans `mode` ou avec un mode inconnu ; `holdId` absent, vide ou en double ;
`bookingRef` vide ; statut inconnu ; corps qui n'est pas du JSON. Base indisponible : 503 `BOOKING_UNAVAILABLE`.

## Lancer et tester

```bash
mvn -pl services/booking-service -am verify
docker compose up --build -d booking-service
curl -s -X POST http://localhost:8086/v1/dossiers -H 'Content-Type: application/json' \
  -d '{"sagaId":"saga-1","totalMinor":24500,"lines":[{"mode":"CAR","holdId":"H-CAR-1","bookingRef":"BR-1"}]}'
```
