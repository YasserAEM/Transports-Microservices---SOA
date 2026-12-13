#!/usr/bin/env bash
# Recette de la phase C : orchestrateur, saga nominale, échec naturel compensé, échec forcé compensé, événements.
# Prérequis : docker compose up --build -d, ponts prêts (environ 90 secondes). Sous Windows : Git Bash.
# Usage : bash demo/verify-phase-c.sh
set -u
cd "$(dirname "$0")/.." || exit 1
ORCH="${ORCH_URL:-http://localhost:8089}"
FAIL=0
TMP="$(mktemp)"
ok() { echo "  OK    $1"; }
ko() { echo "  ECHEC $1"; FAIL=$((FAIL + 1)); }

echo "1) Orchestrateur"
CODE="$(curl -s -o /dev/null -w '%{http_code}' "$ORCH/v1/sagas/saga-inconnue")"
[ "$CODE" = "404" ] && ok "GET /v1/sagas/inconnue (404)" || ko "GET /v1/sagas/inconnue : $CODE au lieu de 404 (orchestrateur démarré ?)"
CODE="$(curl -s -o /dev/null -w '%{http_code}' -X POST "$ORCH/v1/sagas" -H 'Content-Type: application/json' -d '{}')"
[ "$CODE" = "400" ] && ok "POST /v1/sagas sans Idempotency-Key (400)" || ko "POST /v1/sagas sans clé : $CODE au lieu de 400"

echo
echo "2) Scénarios de saga (voir docs/rapport-phase-c.md)"
run() { # $1 titre, $2 script, $3 phrase de succès
  if bash "demo/$2" > "$TMP" 2>&1 && grep -q "$3" "$TMP"; then ok "$1"
  else ko "$1 : relance bash demo/$2 pour le détail"; tail -4 "$TMP" | sed 's/^/        /'; fi
}
run "S1 saga nominale (train, voiture, avion confirmés)" saga-nominal.sh "SAGA NOMINALE OK"
run "S2 échec naturel : vol complet, voiture annulée" saga-echec.sh "ÉCHEC COMPENSÉ OK"
run "S3 échec forcé : train annulé, annulation rejouée sans erreur" saga-echec-force.sh "ÉCHEC FORCÉ COMPENSÉ OK"

echo
echo "3) Événements publiés par l'outbox"
if command -v docker >/dev/null 2>&1; then
  COUNT="$(docker compose logs orchestrator 2>/dev/null | grep -c 'OUTBOX événement publié')"
  [ "${COUNT:-0}" -ge 1 ] && ok "$COUNT événement(s) publié(s) sur RabbitMQ" || ko "aucun événement publié (RabbitMQ healthy ?)"
else
  echo "        docker introuvable : contrôle ignoré"
fi

rm -f "$TMP"
echo
if [ "$FAIL" -eq 0 ]; then echo "PHASE C OK"; else echo "PHASE C : $FAIL contrôle(s) en échec"; exit 1; fi
