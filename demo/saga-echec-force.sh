#!/usr/bin/env bash
# Échec forcé après confirmation du train (scénario S3). L'en-tête X-Demo-Fail-At: CONFIRM_AIR (profil Spring demo,
# actif par défaut dans le docker-compose) fait refuser le confirm du vol par l'orchestrateur : le train déjà confirmé
# est annulé, la voiture et le vol sont libérés. Le script rejoue ensuite deux fois l'annulation du train : aucune
# erreur ne doit apparaître (idempotence).
# Usage : bash demo/saga-echec-force.sh   (variables : GATEWAY_URL, ORCH_URL, BOOKING_URL, RAIL_BRIDGE_URL, SEARCH_DATE)
set -u
GW="${GATEWAY_URL:-http://localhost:8088}"
ORCH="${ORCH_URL:-http://localhost:8089}"
BOOKING="${BOOKING_URL:-http://localhost:8086}"
RAIL_BRIDGE="${RAIL_BRIDGE_URL:-http://localhost:8082}"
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

ACCEPTED="$(curl -s -X POST "$ORCH/v1/sagas" -H "$JSON" -H "X-Demo-Fail-At: CONFIRM_AIR" \
  -H "Idempotency-Key: demo-force-$$-$(date +%s)" -d "$BODY")"
SAGA="$(echo "$ACCEPTED" | sed -n 's/.*"sagaId":"\([^"]*\)".*/\1/p')"
[ -n "$SAGA" ] || { echo "Saga refusée : $ACCEPTED"; exit 1; }
echo "Saga créée : $SAGA"

RESULT=""
for i in $(seq 1 40); do
  RESULT="$(curl -s "$ORCH/v1/sagas/$SAGA")"
  case "$RESULT" in *'"status":"PENDING"'*) sleep 1 ;; *) break ;; esac
done
echo "Résultat : $RESULT"
case "$RESULT" in *'"status":"COMPENSATED"'*) ;; *) echo "Statut COMPENSATED attendu (profil demo actif ? voir docker compose logs orchestrator)"; exit 1 ;; esac

DOSSIER="$(curl -s "$BOOKING/v1/dossiers?sagaId=$SAGA")"
echo "Dossier : $DOSSIER"
case "$DOSSIER" in *'"status":"CANCELLED"'*) ;; *) echo "Dossier CANCELLED attendu"; exit 1 ;; esac

REF="$(echo "$DOSSIER" | grep -o '"mode":"RAIL","holdId":"[^"]*","bookingRef":"[^"]*"' | sed -n 's/.*"bookingRef":"\([^"]*\)".*/\1/p')"
[ -n "$REF" ] || { echo "bookingRef du train introuvable dans le dossier"; exit 1; }
for attempt in 1 2; do
  CODE="$(curl -s -o /dev/null -w '%{http_code}' -X POST "$RAIL_BRIDGE/v1/bookings/$REF/cancel")"
  echo "Annulation rejouée du train ($REF), essai $attempt : HTTP $CODE"
  [ "$CODE" = "204" ] || { echo "204 attendu : l'annulation doit être idempotente"; exit 1; }
done
echo "ÉCHEC FORCÉ COMPENSÉ OK"
