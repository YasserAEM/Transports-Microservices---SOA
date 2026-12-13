#!/usr/bin/env bash
# Échec naturel compensé (scénario S2) : on réserve une voiture puis des places sur le vol Casablanca-Madrid, qui n'en
# a que 3. Le vol refuse (NOT_AVAILABLE) après que la voiture a été réservée : la saga doit annuler la voiture et
# finir COMPENSATED, avec un dossier CANCELLED. (Le pricing-service limite une ligne à 9 unités : on demande
# places + 1, donc au plus 9.)
# Usage : bash demo/saga-echec.sh   (variables : GATEWAY_URL, ORCH_URL, BOOKING_URL, SEARCH_DATE)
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
CAR="$(search Rabat CAR)"; AIR="$(search Madrid AIR)"
[ -n "$CAR" ] || { echo "Aucune voiture disponible le $DATE (stock de démonstration épuisé ? docker compose down -v puis docker compose up -d)."; exit 1; }
[ -n "$AIR" ] || { echo "Vol Casablanca-Madrid introuvable le $DATE : les bridges ont-ils fini de démarrer ?"; exit 1; }
id_of() { echo "$1" | sed -n 's/.*"offerId":"\([^"]*\)".*/\1/p'; }
AVAILABLE="$(echo "$AIR" | sed -n 's/.*"available":\([0-9]*\).*/\1/p')"
[ -n "$AVAILABLE" ] && [ "$AVAILABLE" -lt 9 ] || { echo "Ce vol a $AVAILABLE places : trop pour provoquer un refus avec au plus 9 passagers"; exit 1; }
N=$((AVAILABLE + 1))
PASSENGERS=""
for i in $(seq 1 "$N"); do PASSENGERS="$PASSENGERS{\"firstName\":\"P$i\",\"lastName\":\"Test\"},"; done
BODY="{\"offerIds\":[\"$(id_of "$CAR")\",\"$(id_of "$AIR")\"],\"passengers\":[${PASSENGERS%,}],\"offers\":[$CAR,$AIR]}"
echo "Voiture $(id_of "$CAR") puis vol $(id_of "$AIR") ($AVAILABLE places) pour $N passagers"

ACCEPTED="$(curl -s -X POST "$ORCH/v1/sagas" -H "$JSON" -H "Idempotency-Key: demo-echec-$$-$(date +%s)" -d "$BODY")"
SAGA="$(echo "$ACCEPTED" | sed -n 's/.*"sagaId":"\([^"]*\)".*/\1/p')"
[ -n "$SAGA" ] || { echo "Saga refusée : $ACCEPTED"; exit 1; }
echo "Saga créée : $SAGA"

RESULT=""
for i in $(seq 1 40); do
  RESULT="$(curl -s "$ORCH/v1/sagas/$SAGA")"
  case "$RESULT" in *'"status":"PENDING"'*) sleep 1 ;; *) break ;; esac
done
echo "Résultat : $RESULT"
case "$RESULT" in
  *'"status":"COMPENSATED"'*)
    DOSSIER="$(curl -s "$BOOKING/v1/dossiers?sagaId=$SAGA")"
    echo "Dossier : $DOSSIER"
    case "$DOSSIER" in *'"status":"CANCELLED"'*) echo "ÉCHEC COMPENSÉ OK" ;; *) echo "Dossier CANCELLED attendu"; exit 1 ;; esac ;;
  *) echo "Statut COMPENSATED attendu (voir docker compose logs orchestrator)"; exit 1 ;;
esac
