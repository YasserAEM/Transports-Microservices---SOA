# events

Format commun des événements de saga, partagé par les services qui publient ou consomment sur RabbitMQ.
C'est une bibliothèque Java sans Spring : des `record` immuables et un convertisseur JSON.

| Événement | Clé de routage | Champs propres |
|---|---|---|
| `SagaStarted` | `saga.started` | `offerIds` |
| `StepCompleted` | `saga.step.completed` | `step`, `mode`, `reference` |
| `StepFailed` | `saga.step.failed` | `step`, `mode`, `reason` |
| `BookingConfirmed` | `booking.confirmed` | `dossierId`, `totalMinor` |
| `BookingCompensated` | `booking.compensated` | `reason` |

Tous portent `eventId` (UUID, clé de dédoublonnage), `sagaId`, `traceId` (identifiant de trace OpenTelemetry,
`null` hors d'une trace) et `timestamp` (UTC). En JSON, le champ `type` donne le nom de l'événement.

```json
{"type":"BookingConfirmed","eventId":"6f1c...","sagaId":"saga-42","traceId":"4bf92f35...",
 "timestamp":"2026-12-03T10:15:30Z","dossierId":"d-9","totalMinor":113950}
```

## Utilisation

```java
SagaEvent event = BookingConfirmed.of(sagaId, traceId, dossierId, totalMinor);
String body = EventCodec.toJson(event);                 // corps du message
String exchange = SagaEvent.EXCHANGE;                   // "mobility.events" (topic)
String routingKey = event.routingKey();                 // "booking.confirmed"

SagaEvent received = EventCodec.fromJson(body);         // IllegalArgumentException si invalide
```

Les constructeurs refusent un `eventId` ou un `sagaId` vide, un `timestamp` absent, un montant négatif et une liste
d'offres vide.

## Exchange RabbitMQ

L'exchange `mobility.events` (type topic, durable) est créé au démarrage de RabbitMQ par
`integration/rabbitmq/definitions.json`. Les files sont créées par les consommateurs, qui s'y lient avec la clé de
routage de leur choix (par exemple `booking.#`).

```bash
docker compose up -d rabbitmq
docker compose exec rabbitmq rabbitmqctl list_exchanges name type | grep mobility
```
