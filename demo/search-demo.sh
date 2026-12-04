#!/usr/bin/env bash
# Recherche multimodale par la gateway (étape 8) : un résumé lisible des offres et des modes indisponibles.
# Usage : bash demo/search-demo.sh [origine] [destination] [date]
set -u
GW="${GATEWAY_URL:-http://localhost:8088}"
ORIGIN="${1:-Casablanca}"
DESTINATION="${2:-Rabat}"
DATE="${3:-2026-11-15}"

TOKEN="$(curl -s -X POST "$GW/v1/auth/token" -H 'Content-Type: application/json' \
  -d '{"username":"'"${GATEWAY_USER:-demo}"'","password":"'"${GATEWAY_PASSWORD:-demo}"'"}' \
  | sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p')"
if [ -z "$TOKEN" ]; then echo "ECHEC : pas de jeton (la gateway tourne-t-elle sur $GW ?)"; exit 1; fi

echo "Recherche $ORIGIN -> $DESTINATION le $DATE"
CODE="$(curl -s -o /tmp/search-demo.json -w '%{http_code}' -G "$GW/v1/search" -H "Authorization: Bearer $TOKEN" \
  --data-urlencode "origin=$ORIGIN" --data-urlencode "destination=$DESTINATION" --data-urlencode "date=$DATE")"
echo "HTTP $CODE"

python - <<'PY' 2>/dev/null || cat /tmp/search-demo.json
import json
r = json.load(open('/tmp/search-demo.json'))
for o in r.get('offers', []):
    print("  %-4s %-26s départ %s  %7.2f %s  (%d dispo)" % (o['mode'], o['offerId'], o['departure'], o['priceMinor'] / 100, o['currency'], o['available']))
if not r.get('offers'):
    print("  (aucune offre)")
for u in r.get('unavailableModes', []):
    print("  INDISPONIBLE : %s (%s)" % (u['mode'], u['reason']))
print("  complete =", r.get('complete'))
PY
