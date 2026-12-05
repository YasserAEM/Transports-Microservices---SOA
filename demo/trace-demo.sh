#!/usr/bin/env bash
# Trace de bout en bout (étape 10) : une recherche passe par la gateway, les bridges et le carsharing.
# Le script impose le traceId, attend Jaeger, puis liste les services présents dans la trace.
# Prérequis : pile démarrée (gateway, rail-bridge, air-bridge, carsharing-service, jaeger, rail, air).
# Usage : bash demo/trace-demo.sh   (variables : GATEWAY_URL, JAEGER_URL, GATEWAY_USER, GATEWAY_PASSWORD)
set -u
GW="${GATEWAY_URL:-http://localhost:8088}"
JAEGER="${JAEGER_URL:-http://localhost:16686}"
JSON='Content-Type: application/json'
# Fichier relatif : sous Git Bash, /tmp n'est pas le même dossier pour curl (Git Bash) et python (Windows).
TRACE_FILE=".trace-demo.json"
rm -f "$TRACE_FILE"
trap 'rm -f "$TRACE_FILE"' EXIT

TOKEN="$(curl -s -X POST "$GW/v1/auth/token" -H "$JSON" \
  -d "{\"username\":\"${GATEWAY_USER:-demo}\",\"password\":\"${GATEWAY_PASSWORD:-demo}\"}" \
  | sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p')"
[ -n "$TOKEN" ] || { echo "Pas de jeton : la gateway tourne-t-elle sur $GW ?"; exit 1; }

# 32 chiffres hexadécimaux au hasard (sans dépendre de /proc, absent sous Git Bash).
TRACE_ID="$(python -c 'import uuid; print(uuid.uuid4().hex)')"
echo "traceId imposé : $TRACE_ID"

CODE="$(curl -s -o /dev/null -w '%{http_code}' \
  -H "Authorization: Bearer $TOKEN" -H "traceparent: 00-$TRACE_ID-0123456789abcdef-01" \
  "$GW/v1/search?origin=Casablanca&destination=Rabat&date=2026-11-15")"
echo "GET /v1/search : HTTP $CODE"

# Chaque service exporte ses spans par lots : la trace arrive en plusieurs fois. On attend donc que les quatre
# services attendus y figurent, au lieu de lire la trace dès les premiers spans.
echo "Attente de la trace dans Jaeger (30 secondes au plus)..."
for i in $(seq 1 30); do
  if curl -fs "$JAEGER/api/traces/$TRACE_ID" -o "$TRACE_FILE" 2>/dev/null && python - "$TRACE_FILE" <<'PY'
import json, sys
d = json.load(open(sys.argv[1], encoding="utf-8"))["data"][0]
found = {p["serviceName"] for p in d["processes"].values()}
sys.exit(0 if {"gateway", "rail-bridge", "air-bridge", "carsharing-service"} <= found else 1)
PY
  then break; fi
  sleep 1
done
[ -s "$TRACE_FILE" ] || { echo "ECHEC : Jaeger n'a pas reçu la trace $TRACE_ID"; exit 1; }

python - "$TRACE_ID" "$TRACE_FILE" <<'PY'
import json, sys
data = json.load(open(sys.argv[2], encoding="utf-8"))["data"][0]
names = {pid: p["serviceName"] for pid, p in data["processes"].items()}
spans = data["spans"]
by_service = {}
for s in spans:
    by_service.setdefault(names[s["processID"]], []).append(s["operationName"])
print(f"\n{len(spans)} spans, {len(by_service)} services :")
for service in sorted(by_service):
    ops = sorted(set(by_service[service]))
    print(f"  {service:22} {len(by_service[service]):2} spans  ({', '.join(ops[:3])}{'…' if len(ops) > 3 else ''})")
expected = {"gateway", "rail-bridge", "air-bridge", "carsharing-service"}
missing = expected - set(by_service)
print()
if missing:
    print("ECHEC : services absents de la trace : " + ", ".join(sorted(missing)))
    sys.exit(1)
print("TRACE OK : gateway, bridges et carsharing sont dans la même trace")
print(f"Ouvre : http://localhost:16686/trace/{sys.argv[1]}")
PY
