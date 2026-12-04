# notification-service

Microservice de notification de la phase B. Il écoute RabbitMQ, transforme les événements de fin de réservation en
notifications (écrites en base et dans les logs) et ne notifie jamais deux fois le même événement. Base H2 propre
(`/data/notification`), port hôte 8087.

## Ce qu'il consomme

Sa file `notification.events` est liée à l'exchange `mobility.events` avec la clé `booking.#` :

| Événement | Clé de routage | Notification |
|---|---|---|
| `BookingConfirmed` | `booking.confirmed` | « Votre réservation est confirmée (dossier …) : total … MAD » |
| `BookingCompensated` | `booking.compensated` | « Votre réservation a été annulée : <raison> » |

Les autres événements de saga ne sont pas liés à la file. Un événement valide d'un autre type qui arriverait quand
même est ignoré et journalisé.

## Dédoublonnage par `eventId`

RabbitMQ garantit « au moins une fois » : un message peut arriver deux fois. La colonne `event_id` de la table
`notifications` est unique, donc une seconde livraison ne crée rien (`NOTIFICATION doublon ignoré` dans les logs),
y compris quand deux livraisons arrivent en même temps (testé avec 6 appels en parallèle).

## Messages invalides et pannes

- Un message qui n'est pas un événement valide est rejeté sans être remis dans la file, et part dans la file
  `notification.events.dlq` (visible dans l'interface RabbitMQ).
- Une erreur temporaire (base indisponible) est réessayée 3 fois, puis le message part dans la même file d'attente
  des rejets.
- Si le service est arrêté, les messages attendent dans `notification.events` (file durable) et sont traités au
  redémarrage.

## API de lecture

| Requête | Résultat |
|---|---|
| `GET /v1/notifications?sagaId=<id>` | les notifications de la saga, de la plus ancienne à la plus récente |
| `GET /v1/notifications` | les 50 dernières |

## Lancer et tester

```bash
mvn -pl services/notification-service -am verify
docker compose up -d --build rabbitmq notification-service
bash demo/publish-test-event.sh
docker compose logs notification-service | tail -20
```
