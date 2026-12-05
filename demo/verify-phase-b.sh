#!/usr/bin/env bash
# Vérification de bout en bout de la phase B, sur la pile démarrée par `docker compose up --build -d` :
# santé, jeton, recherche des trois modes, réservation relayée, notification non dupliquée, configuration du traçage.
# Usage : bash demo/verify-phase-b.sh   (variables : GATEWAY_URL, GATEWAY_USER, GATEWAY_PASSWORD)
set -u
GW="${GATEWAY_URL:-http://localhost:8088}"
JSON='Content-Type: application/json'
fails=0

check() { # $1 libellé, $2 attendu, $3 obtenu
  if [ "$2" = "$3" ]; then echo "  OK    $1 ($3)"; else echo "  ECHEC $1 : attendu $2, obtenu $3"; fails=$((fails + 1)); fi
}

# Lit un JSON sur l'entrée standard et affiche : les modes des offres (triés, sans doublon), puis complete.
modes_of() {
  python -c '
import json, sys
r = json.load(sys.stdin)
print(",".join(sorted({o["mode"] for o in r.get("offers", [])})) + " complete=" + str(r.get("complete")).lower())
' 2>/dev/null || echo "illisible"
}

echo "1) Gateway et jeton"
check "GET /v1/health" 200 "$(curl -s -o /dev/null -w '%{http_code}' "$GW/v1/health")"
check "GET /v1/search sans jeton" 401 "$(curl -s -o /dev/null -w '%{http_code}' "$GW/v1/search?origin=Casablanca&destination=Rabat&date=2026-11-15")"
TOKEN="$(curl -s -X POST "$GW/v1/auth/token" -H "$JSON" \
  -d "{\"username\":\"${GATEWAY_USER:-demo}\",\"password\":\"${GATEWAY_PASSWORD:-demo}\"}" \
  | sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p')"
if [ -z "$TOKEN" ]; then
  echo "  ECHEC pas de jeton : la gateway tourne-t-elle sur $GW ?"
  exit 1
fi
echo "  OK    POST /v1/auth/token (jeton obtenu)"
AUTH="Authorization: Bearer $TOKEN"

echo
echo "2) Recherche multimodale (les bridges peuvent mettre 20 secondes à répondre après le démarrage)"
ALL=""
for attempt in 1 2 3 4; do
  ALL="$(curl -s -G "$GW/v1/search" -H "$AUTH" --data-urlencode origin=Casablanca \
    --data-urlencode destination=Rabat --data-urlencode date=2026-11-15 | modes_of)"
  [ "$ALL" = "CAR,RAIL complete=true" ] && break
  [ "$attempt" -lt 4 ] && { echo "        essai $attempt : $ALL, nouvel essai dans 10 secondes"; sleep 10; }
done
# Casablanca -> Rabat : le rail et la voiture ont des offres ; `complete=true` prouve que l'avion a aussi répondu
# (sans vol sur ce trajet : les données de démonstration n'ont aucun trajet commun aux trois modes).
check "Casablanca -> Rabat, tous modes (rail, voiture, avion répond)" "CAR,RAIL complete=true" "$ALL"
ONLY_AIR="$(curl -s -G "$GW/v1/search" -H "$AUTH" --data-urlencode origin=Casablanca \
  --data-urlencode destination=Paris --data-urlencode date=2026-11-15 --data-urlencode modes=AIR | modes_of)"
check "Casablanca -> Paris, avion seul" "AIR complete=true" "$ONLY_AIR"
ONLY_CAR="$(curl -s -G "$GW/v1/search" -H "$AUTH" --data-urlencode origin=Casablanca \
  --data-urlencode destination=Rabat --data-urlencode date=2026-11-15 --data-urlencode modes=CAR | modes_of)"
check "recherche limitée à CAR" "CAR complete=true" "$ONLY_CAR"
check "date invalide" 400 "$(curl -s -o /dev/null -w '%{http_code}' -G "$GW/v1/search" -H "$AUTH" \
  --data-urlencode origin=Casablanca --data-urlencode destination=Rabat --data-urlencode date=15-11-2026)"

echo
echo "3) Réservation relayée à l'orchestrateur (502 tant que C n'a pas ajouté le sien, 202 ensuite)"
check "POST /v1/bookings sans Idempotency-Key" 400 "$(curl -s -o /dev/null -w '%{http_code}' -X POST "$GW/v1/bookings" \
  -H "$AUTH" -H "$JSON" -d '{"offerIds":["o-1"],"passengers":[{"firstName":"Ada","lastName":"Lovelace"}]}')"
BOOKING="$(curl -s -o /dev/null -w '%{http_code}' -X POST "$GW/v1/bookings" -H "$AUTH" -H "$JSON" \
  -H "Idempotency-Key: verify-$$" -d '{"offerIds":["o-1"],"passengers":[{"firstName":"Ada","lastName":"Lovelace"}]}')"
if [ "$BOOKING" = "202" ] || [ "$BOOKING" = "502" ]; then
  echo "  OK    POST /v1/bookings valide ($BOOKING)"
else
  echo "  ECHEC POST /v1/bookings valide : attendu 202 ou 502, obtenu $BOOKING"; fails=$((fails + 1))
fi

echo
echo "4) Notification non dupliquée (même événement publié deux fois sur RabbitMQ)"
if bash "$(dirname "$0")/publish-test-event.sh" >/dev/null 2>&1; then
  echo "  OK    une seule notification pour deux publications"
else
  echo "  ECHEC notification dupliquée ou absente : relance bash demo/publish-test-event.sh pour le détail"
  fails=$((fails + 1))
fi

echo
echo "5) Traçage"
if bash "$(dirname "$0")/check-tracing-config.sh" >/dev/null 2>&1; then
  echo "  OK    les 7 services portent l'agent et un nom distinct"
else
  echo "  ECHEC configuration du traçage : relance bash demo/check-tracing-config.sh"
  fails=$((fails + 1))
fi

echo
if [ "$fails" -eq 0 ]; then echo "PHASE B OK"; else echo "PHASE B : $fails contrôle(s) en échec"; exit 1; fi
