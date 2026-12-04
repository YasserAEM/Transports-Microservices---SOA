#!/usr/bin/env bash
# Démonstration de la gateway (étape 7) : refus sans jeton, refus d'un mauvais mot de passe, jeton, appel protégé.
# Usage : bash demo/gateway-demo.sh   (variables : GATEWAY_URL, GATEWAY_USER, GATEWAY_PASSWORD)
set -u
GW="${GATEWAY_URL:-http://localhost:8088}"
USER_NAME="${GATEWAY_USER:-demo}"
PASSWORD="${GATEWAY_PASSWORD:-demo}"
JSON='Content-Type: application/json'
fails=0

check() { # $1 libellé, $2 attendu, $3 obtenu
  if [ "$2" = "$3" ]; then echo "  OK    $1 (HTTP $3)"; else echo "  ECHEC $1 : attendu HTTP $2, obtenu HTTP $3"; fails=$((fails + 1)); fi
}

echo "1) Sans jeton, la gateway refuse :"
check "GET /v1/quotes/x sans jeton" 401 "$(curl -s -o /dev/null -w '%{http_code}' "$GW/v1/quotes/x")"

echo "2) Avec un mauvais mot de passe, pas de jeton :"
check "POST /v1/auth/token" 401 "$(curl -s -o /dev/null -w '%{http_code}' -X POST "$GW/v1/auth/token" -H "$JSON" \
  -d "{\"username\":\"$USER_NAME\",\"password\":\"mauvais\"}")"

echo "3) Avec les bons identifiants, la gateway donne un jeton :"
RESPONSE="$(curl -s -X POST "$GW/v1/auth/token" -H "$JSON" -d "{\"username\":\"$USER_NAME\",\"password\":\"$PASSWORD\"}")"
echo "  $RESPONSE" | cut -c1-120
TOKEN="$(echo "$RESPONSE" | sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p')"
if [ -z "$TOKEN" ]; then echo "  ECHEC aucun jeton reçu"; exit 1; fi

echo "4) Avec le jeton, un devis passe par la gateway jusqu'au pricing-service :"
BODY='{"offers":[{"offerId":"RAIL:T1","mode":"RAIL","priceMinor":20000,"quantity":1},{"offerId":"AIR:F1","mode":"AIR","priceMinor":50000,"quantity":1}]}'
CODE="$(curl -s -o /tmp/gateway-demo-quote.json -w '%{http_code}' -X POST "$GW/v1/quotes" \
  -H "Authorization: Bearer $TOKEN" -H "$JSON" -d "$BODY")"
check "POST /v1/quotes avec jeton" 200 "$CODE"
python -m json.tool < /tmp/gateway-demo-quote.json 2>/dev/null | head -12

echo "5) Un jeton falsifié est refusé :"
check "GET /v1/quotes/x avec un faux jeton" 401 "$(curl -s -o /dev/null -w '%{http_code}' \
  -H "Authorization: Bearer ${TOKEN}x" "$GW/v1/quotes/x")"

echo
if [ "$fails" -eq 0 ]; then echo "GATEWAY OK"; else echo "GATEWAY : $fails contrôle(s) en échec"; exit 1; fi
