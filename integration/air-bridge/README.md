# Bridge aérien SOAP → REST

Depuis la racine du dépôt, avec Java 17 :

```bash
mvn clean verify
docker compose up --build -d
bash verify.sh
```

Le bridge expose Provider v1 sur le port hôte 8083. XJC génère les types JAXB
dans `target/` depuis la copie du XSD dans `src/main/resources/soap/`, à côté
du WSDL téléchargé. Le build et le démarrage se passent de connexion SOAP.
`AirSoapClient` utilise Spring Web Services, WebServiceTemplate et Jaxb2Marshaller.
`AIR_SOAP_URL` vaut par défaut `http://localhost:8081/ws` et Compose fournit
`http://air:8080/ws`. Les délais de connexion et de lecture sont de 3 et 5 secondes.

AirProvider ajoute `AIR:` au flightId pour construire offerId. Les références
de maintien et de réservation restent opaques, comme pour le rail. Le XSD
déclare departure et arrival comme chaînes ISO-8601. Tout décalage explicite
est conservé. À défaut, les deux heures sont interprétées dans Africa/Casablanca,
y compris pour une arrivée internationale. Une arrivée absente ou vide donne null.

Le WSDL ne déclare aucun fault typé. Les motifs métier observés pour hold et
confirm donnent un 409. Un changement de libellé peut donc produire un 503,
comme les autres erreurs SOAP. La clé Idempotency-Key est obligatoire pour hold.
Sa persistance reste à implémenter et rejouer une clé peut maintenir des places
supplémentaires. L’annulation idempotente est déléguée au partenaire.

## Vérification HTTP

Ce scénario Bash utilise `curl` et `jq`. Il vérifie la restitution des places
et conserve une référence à annuler si une étape échoue après une réservation.

```bash
set -euo pipefail
base=http://localhost:8083/v1
search() {
  curl -fsS -G "$base/offers" \
    --data-urlencode origin=Rabat --data-urlencode destination=Paris \
    --data-urlencode date=2026-11-15
}
hold() {
  curl -fsS -H "Idempotency-Key: air-smoke-$$-$1" \
    -H 'Content-Type: application/json' \
    --data "$(jq -nc --arg id "$offer" '{offerId:$id,quantity:1}')" "$base/holds"
}
cancel() {
  local status
  status=$(curl -fsS -o /dev/null -w '%{http_code}' -X POST "$base/bookings/$1/cancel")
  printf 'Annulation %s → HTTP %s\n' "$1" "$status"
  test "$status" = 204
}
check_places() {
  search | jq -e --arg id "$offer" --argjson count "$1" \
    'any(.[]; .offerId == $id and .available == $count)'
}
ref=
trap 'if [[ -n "$ref" ]]; then cancel "$ref"; fi' EXIT
offers=$(search)
printf '%s\n' "$offers" | jq .
offer=$(jq -er '.[0].offerId' <<<"$offers")
available=$(jq -er '.[0].available | select(. > 0)' <<<"$offers")
jq -e '.[0] | .mode == "AIR" and .currency == "MAD" and
  .offerId == ("AIR:" + .providerRef) and
  (.departure | test("T[0-9:]+(Z|[+-][0-9]{2}:[0-9]{2})$"))' <<<"$offers"

ref=$(hold 1 | jq -er .holdId)
check_places "$((available - 1))"
printf 'Maintien %s\n' "$ref"
booking=$(curl -fsS -X POST "$base/holds/$ref/confirm" | jq -er .bookingRef)
ref=$booking
printf 'Réservation %s\n' "$ref"
cancel "$ref"
check_places "$available"
cancel "$ref"
check_places "$available"
ref=

ref=$(hold 2 | jq -er .holdId)
check_places "$((available - 1))"
cancel "$ref"
check_places "$available"
ref=

response=$(curl -sS -w '\n%{http_code}' -H "Idempotency-Key: air-smoke-$$-excess" \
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

### Places insuffisantes, saisie invalide et panne du partenaire

Depuis la racine du dépôt, dans un environnement de démonstration :

```bash
base=http://localhost:8083/v1
query="$base/offers?origin=Casablanca&destination=Madrid&date=2026-11-15"
curl -sS "$query" | jq .
curl -i -H 'Content-Type: application/json' -H 'Idempotency-Key: madrid-4' \
  -d '{"offerId":"AIR:AIR-CMN-MAD-1800","quantity":4}' "$base/holds"  # 409
curl -i "${query/2026-11-15/2026-11-31}"  # 400
docker compose stop air
curl -i "$query"  # 503
docker compose start air
curl --retry 20 --retry-delay 1 -fsS "$query" | jq .
```
