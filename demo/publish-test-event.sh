#!/usr/bin/env bash
# Publie DEUX FOIS le même événement BookingConfirmed (même eventId) sur RabbitMQ, puis affiche les
# notifications créées : il doit y en avoir une seule. Prérequis : docker compose up -d rabbitmq notification-service
set -euo pipefail

RABBIT="${RABBIT_URL:-http://localhost:15672}"
NOTIF="${NOTIFICATION_URL:-http://localhost:8087}"
SAGA="demo-saga-$(date +%s)"
EVENT="demo-event-$(date +%s)"
NOW="$(date -u +%Y-%m-%dT%H:%M:%SZ)"

EVENT_JSON="{\"type\":\"BookingConfirmed\",\"eventId\":\"$EVENT\",\"sagaId\":\"$SAGA\",\"traceId\":null,\"timestamp\":\"$NOW\",\"dossierId\":\"d-demo\",\"totalMinor\":113950}"
# L'API HTTP de RabbitMQ attend le message sous forme de chaîne : on échappe les guillemets.
ESCAPED="${EVENT_JSON//\"/\\\"}"
BODY="{\"properties\":{\"content_type\":\"application/json\",\"message_id\":\"$EVENT\"},\"routing_key\":\"booking.confirmed\",\"payload\":\"$ESCAPED\",\"payload_encoding\":\"string\"}"

for attempt in 1 2; do
  echo "Publication $attempt de $EVENT (saga $SAGA) :"
  curl -s -u mobility:mobility -H "content-type: application/json" -X POST \
    "$RABBIT/api/exchanges/%2F/mobility.events/publish" -d "$BODY"
  echo
done

sleep 3
echo "Notifications de la saga $SAGA :"
RESULT="$(curl -s "$NOTIF/v1/notifications?sagaId=$SAGA")"
echo "$RESULT"
COUNT="$(printf '%s' "$RESULT" | grep -o '"notificationId"' | wc -l | tr -d ' ')"
echo
if [ "$COUNT" = "1" ]; then
  echo "OK : l'événement a été publié 2 fois, une seule notification existe."
else
  echo "ECHEC : $COUNT notification(s) au lieu d'une."
  exit 1
fi
