# Bridge ferroviaire CORBA → REST

Depuis la racine du dépôt, lancer `mvn clean verify` avec le JDK 17, puis
`docker compose up --build -d` et `bash verify.sh`. Le bridge écoute sur
`http://localhost:8082`. Il lit l’IOR configuré par `RAIL_IOR_FILE`
(`/ior/RailBooking.ior` par défaut) à chaque appel, pour accepter sa publication
tardive et son remplacement par le serveur. L’indisponibilité renvoie HTTP 503.

Les heures locales du rail sont interprétées dans `Africa/Casablanca` et
exposées avec le décalage UTC de la date du trajet. La recherche accepte une
date calendaire `AAAA-MM-JJ`. Le bridge renvoie les erreurs de saisie en HTTP 400
avec le schéma `ErrorResponse` et le code `INVALID_REQUEST`, conformément à OpenAPI.

`Idempotency-Key` est obligatoire pour créer un hold. La garantie d’idempotence
des holds reste à implémenter. Rejouer la même clé peut créer un nouveau hold.
L’annulation est idempotente via le serveur rail.

## Vérification HTTP

Ce scénario Bash utilise `curl` et `jq`. Il vérifie la restitution des places
et conserve une référence à annuler si une étape échoue après une réservation.

```bash
set -euo pipefail
base=http://localhost:8082/v1
search() {
  curl -fsS -G "$base/offers" \
    --data-urlencode origin=Casablanca --data-urlencode destination=Rabat \
    --data-urlencode date=2026-11-15
}
hold() {
  curl -fsS -H "Idempotency-Key: rail-smoke-$$-$1" \
    -H 'Content-Type: application/json' \
    --data "$(jq -nc --arg id "$offer" '{offerId:$id,quantity:1}')" "$base/holds"
}
cancel() {
  local status
  status=$(curl -fsS -o /dev/null -w '%{http_code}' -X POST "$base/bookings/$1/cancel")
  printf 'Annulation %s → HTTP %s\n' "$1" "$status"
  test "$status" = 204
}
ref=
trap 'if [[ -n "$ref" ]]; then cancel "$ref"; fi' EXIT
offers=$(search)
printf '%s\n' "$offers" | jq .
offer=$(jq -er '.[0].offerId' <<<"$offers")
available=$(jq -er '.[0].available | select(. > 0)' <<<"$offers")
jq -e '.[0] | .mode == "RAIL" and .currency == "MAD" and
  .offerId == ("RAIL:" + .providerRef) and
  (.departure | test("T[0-9:]+(Z|[+-][0-9]{2}:[0-9]{2})$"))' <<<"$offers"

ref=$(hold 1 | jq -er .holdId)
printf 'Maintien %s\n' "$ref"
booking=$(curl -fsS -X POST "$base/holds/$ref/confirm" | jq -er .bookingRef)
ref=$booking
printf 'Réservation %s\n' "$ref"
cancel "$ref"
cancel "$ref"
ref=

ref=$(hold 2 | jq -er .holdId)
cancel "$ref"
ref=

response=$(curl -sS -w '\n%{http_code}' -H "Idempotency-Key: rail-smoke-$$-excess" \
  -H 'Content-Type: application/json' \
  --data "$(jq -nc --arg id "$offer" --argjson qty "$((available + 1))" \
    '{offerId:$id,quantity:$qty}')" "$base/holds")
body=${response%$'\n'*}
status=${response##*$'\n'}
printf 'Quantité excessive → HTTP %s %s\n' "$status" "$body"
if [[ "$status" == 200 ]]; then ref=$(jq -er .holdId <<<"$body"); fi
test "$status" = 409
jq -e '.code == "NOT_AVAILABLE" and (.message | type == "string")' <<<"$body"
search | jq -e --arg id "$offer" --argjson count "$available" \
  'any(.[]; .offerId == $id and .available == $count)'
```
