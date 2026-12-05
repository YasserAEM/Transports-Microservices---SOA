# ADR 005 — RabbitMQ plutôt que Kafka pour les événements de saga

**Statut** — Acceptée et mise en œuvre en phase B.

## Contexte et problématique

Les services doivent s'informer d'une fin de réservation sans s'appeler directement : le booking-service publie la confirmation ou l'annulation d'un dossier, le notification-service la reçoit et prévient l'utilisateur. Le bus doit rester simple à lancer dans un `docker compose`, survivre à l'arrêt d'un consommateur et ne pas perdre un événement important.

## Options envisagées

Kafka conserve les messages dans un journal rejouable et partitionné, et vise des volumes très élevés. Cela suppose un cluster (ou au moins un broker configuré avec ses rôles), une gestion des partitions et des offsets, et des clients plus complexes. RabbitMQ route des messages vers des files avec des échanges (exchanges) et des clés de routage, confirme et réessaie les livraisons, et se lance avec une seule image.

## Décision retenue

RabbitMQ 3.13 avec un exchange `mobility.events` de type topic, durable, créé au démarrage par `definitions.json`. Les clés de routage sont `saga.started`, `saga.step.completed`, `saga.step.failed`, `booking.confirmed` et `booking.compensated`. Chaque consommateur crée sa file et choisit ce qu'il écoute : `notification.events` est liée avec `booking.#`. Le format des événements est partagé dans la bibliothèque `integration/events`, avec un `eventId` (clé de dédoublonnage), un `sagaId` et un `traceId`.

La fiabilité repose sur trois mécanismes. Le booking-service écrit l'événement dans sa base, dans la même transaction que le dossier (patron outbox), et un relais le publie ensuite : si RabbitMQ est arrêté, rien n'est perdu. La garantie est « au moins une fois », donc le notification-service dédoublonne avec l'index unique sur `event_id`. Un message invalide ou en échec répété part dans la file `notification.events.dlq` au lieu de bloquer la file.

## Justification

Le besoin est un routage simple entre quelques services avec un faible volume, pas l'analyse d'un flux massif. Les files durables, les échanges par clé de routage et la file des rejets répondent à ce besoin sans cluster. Le rejeu d'historique, point fort de Kafka, n'est pas demandé : l'état de référence est dans les bases, pas dans le bus.

## Conséquences positives et négatives

Un seul conteneur, une interface d'administration (port 15672) pour voir les files et les messages rejetés, et des tests faciles. En contrepartie, un message consommé disparaît : on ne peut pas reconstruire l'état en relisant l'historique, et une montée en charge importante demanderait de revoir ce choix.

## Limites

Si aucune file n'est liée à l'exchange quand un événement part, RabbitMQ l'écarte : les files sont créées par les consommateurs, donc le notification-service doit avoir démarré au moins une fois. L'ordre n'est garanti qu'au sein d'une file. Le mot de passe `mobility/mobility` est une valeur de démonstration.
