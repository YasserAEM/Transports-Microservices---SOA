#!/usr/bin/env bash
# Saga nominale (étape 5) : cherche de vraies offres via la gateway, puis les envoie DIRECTEMENT à l'orchestrateur
# (la gateway ne joint pas encore le champ "offers" tant que la personne B n'a pas livré cette évolution).
# Usage : bash demo/saga-nominal.sh   (variables : GATEWAY_URL, ORCH_URL, BOOKING_URL, SEARCH_DATE)
set -u
GW="${GATEWAY_URL:-http://localhost:8088}"
ORCH="${ORCH_URL:-http://localhost:8089}"
BOOKING="${BOOKING_URL:-http://localhost:8086}"
DATE="${SEARCH_DATE:-2026-11-15}"
JSON='Content-Type: application/json'

TOKEN="$(curl -s -X POST "$GW/v1/auth/token" -H "$JSON" \
  -d "{\"username\":\"${GATEWAY_USER:-demo}\",\"password\":\"${GATEWAY_PASSWORD:-demo}\"}" \
  | sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p')"
[ -n "$TOKEN" ] || { echo "Pas de jeton : la gateway tourne-t-elle sur $GW ?"; exit 1; }

search() { # $1 destination, $2 mode
  curl -s -G "$GW/v1/search" -H "Authorization: Bearer $TOKEN" --data-urlencode origin=Casablanca \
    --data-urlencode destination="$1" --data-urlencode date="$DATE" --data-urlencode modes="$2" \
    | sed -n 's/.*"offers":\[\(.*\)\],"unavailableModes".*/\1/p' | grep -o '{[^{}]*}' | grep -v '"available":0}' | head -1
}
RAIL="$(search Rabat RAIL)"; CAR="$(search Rabat CAR)"; AIR="$(search Paris AIR)"
for pair in "RAIL:$RAIL" "CAR:$CAR" "AIR:$AIR"; do
  [ -n "${pair#*:}" ] || { echo "Aucune offre ${pair%%:*} disponible le $DATE : bridges pas prêts, ou stock de démonstration épuisé (réinitialise avec : docker compose down -v puis docker compose up -d)."; exit 1; }
done
id_of() { echo "$1" | sed -n 's/.*"offerId":"\([^"]*\)".*/\1/p'; }
BODY="{\"offerIds\":[\"$(id_of "$RAIL")\",\"$(id_of "$CAR")\",\"$(id_of "$AIR")\"],\"passengers\":[{\"firstName\":\"Sara\",\"lastName\":\"Alami\"}],\"offers\":[$RAIL,$CAR,$AIR]}"
echo "Offres retenues : $(id_of "$RAIL"), $(id_of "$CAR"), $(id_of "$AIR")"

KEY="demo-saga-$$-$(date +%s)"
ACCEPTED="$(curl -s -X POST "$ORCH/v1/sagas" -H "$JSON" -H "Idempotency-Key: $KEY" -d "$BODY")"
SAGA="$(echo "$ACCEPTED" | sed -n 's/.*"sagaId":"\([^"]*\)".*/\1/p')"
[ -n "$SAGA" ] || { echo "Saga refusée : $ACCEPTED"; exit 1; }
echo "Saga créée : $SAGA"

RESULT=""
for i in $(seq 1 30); do
  RESULT="$(curl -s "$ORCH/v1/sagas/$SAGA")"
  case "$RESULT" in *'"status":"PENDING"'*) sleep 1 ;; *) break ;; esac
done
echo "Résultat : $RESULT"
case "$RESULT" in
  *'"status":"CONFIRMED"'*)
    echo "Dossier : $(curl -s "$BOOKING/v1/dossiers?sagaId=$SAGA")"
    echo "SAGA NOMINALE OK" ;;
  *) echo "SAGA NOMINALE : échec (voir docker compose logs orchestrator)"; exit 1 ;;
esac
