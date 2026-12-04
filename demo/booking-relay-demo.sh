#!/usr/bin/env bash
# Démonstration du relais de réservation (étape 9) : validation par la gateway, puis relais vers l'orchestrateur.
# Sans orchestrateur démarré (il est écrit par la personne C), un envoi valide doit répondre 502 : la gateway a
# validé la demande et essayé de la relayer. Avec l'orchestrateur, la réponse attendue est 202 avec un sagaId.
# Usage : bash demo/booking-relay-demo.sh   (variables : GATEWAY_URL, GATEWAY_USER, GATEWAY_PASSWORD, EXPECTED_VALID)
set -u
GW="${GATEWAY_URL:-http://localhost:8088}"
EXPECTED_VALID="${EXPECTED_VALID:-502}"
JSON='Content-Type: application/json'
fails=0

check() { # $1 libellé, $2 attendu, $3 obtenu
  if [ "$2" = "$3" ]; then echo "  OK    $1 (HTTP $3)"; else echo "  ECHEC $1 : attendu HTTP $2, obtenu HTTP $3"; fails=$((fails + 1)); fi
}

TOKEN="$(curl -s -X POST "$GW/v1/auth/token" -H "$JSON" \
  -d "{\"username\":\"${GATEWAY_USER:-demo}\",\"password\":\"${GATEWAY_PASSWORD:-demo}\"}" \
  | sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p')"
[ -n "$TOKEN" ] || { echo "Pas de jeton : la gateway tourne-t-elle sur $GW ?"; exit 1; }
AUTH="Authorization: Bearer $TOKEN"
VALID='{"offerIds":["o-1"],"passengers":[{"firstName":"Ada","lastName":"Lovelace"}]}'

post() { # $1 corps, $2.. en-têtes supplémentaires
  local body="$1"; shift
  curl -s -o /dev/null -w '%{http_code}' -X POST "$GW/v1/bookings" -H "$AUTH" -H "$JSON" "$@" -d "$body"
}

echo "1) Demandes invalides, refusées par la gateway :"
check "sans Idempotency-Key" 400 "$(post "$VALID")"
check "offerIds vide" 400 "$(post '{"offerIds":[],"passengers":[{"firstName":"Ada","lastName":"L"}]}' -H 'Idempotency-Key: k1')"
check "passager sans lastName" 400 "$(post '{"offerIds":["o-1"],"passengers":[{"firstName":"Ada"}]}' -H 'Idempotency-Key: k2')"
check "corps illisible" 400 "$(post 'pas du json' -H 'Idempotency-Key: k3')"

echo
echo "2) Demande valide, relayée à l'orchestrateur :"
check "POST /v1/bookings" "$EXPECTED_VALID" "$(post "$VALID" -H 'Idempotency-Key: demo-'"$$")"

echo
if [ "$fails" -eq 0 ]; then echo "RELAIS OK"; else echo "RELAIS : $fails contrôle(s) en échec"; exit 1; fi
