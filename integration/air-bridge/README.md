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
comme les autres erreurs SOAP.

## Journal des opérations

Une instance du bridge possède une base H2 embarquée. En local, le fichier est
`./data/air.mv.db`. Compose configure `SPRING_DATASOURCE_URL` et monte le
volume nommé `air-requests` sous `/data`. Les commits H2 utilisent
`WRITE_DELAY=0`. Conserver le volume lors des recréations.

La table `processed_requests` porte un identifiant interne et une contrainte
unique sur `(operation, request_key)`. Pour HOLD, la clé est l’en-tête obligatoire
et les paramètres normalisés sont la quantité entière, un deux-points puis
l’offerId exact. Pour CONFIRM, la clé et le paramètre sont le holdId. L’en-tête
facultatif est conservé dans `caller_key` au premier appel. La table contient
aussi `state`, `result_ref`, `rejection_reason`, `created_at` et `updated_at`.

Le bridge valide la saisie, insère et valide une ligne IN_PROGRESS, puis appelle
le partenaire hors transaction. Il valide SUCCEEDED avec la référence avant
le HTTP 200. Un rejeu renvoie la référence historique, même après expiration ou
annulation. Une nouvelle clé de hold déclenche une opération distincte.
L’annulation appelle toujours le partenaire avec le holdId ou le bookingRef.

| HTTP | Code ErrorResponse | Action pour la saga |
|---|---|---|
| 400 | INVALID_REQUEST | Corriger la saisie. |
| 409 | NOT_AVAILABLE | Refus métier certain, mémorisé en REJECTED. Compenser les étapes déjà exécutées. |
| 409 | IDEMPOTENCY_CONFLICT | Vérifier la clé et le contenu du hold avant de poursuivre. |
| 409 | REQUEST_IN_PROGRESS | Attendre puis interroger avec la même identité et les mêmes paramètres. |
| 503 | JOURNAL_UNAVAILABLE | Accès au journal impossible avant envoi par cette tentative. Reprendre avec la même identité. |
| 503 | OUTCOME_UNCERTAIN | Suspendre la saga et rapprocher l’opération avec le partenaire. Changer de clé risque de créer un doublon. |
| 503 | PROVIDER_UNAVAILABLE | Recherche ou annulation indisponible. Rejouer l’annulation avec la même référence. |

Un timeout, une réponse inexploitable ou une panne entre exécution distante et
commit local peuvent laisser une opération appliquée sans référence connue.
Le bridge mémorise UNCERTAIN si la base est accessible. Si l’écriture finale
échoue, la ligne initiale peut rester IN_PROGRESS. Au redémarrage, toutes les
lignes IN_PROGRESS deviennent UNCERTAIN avant de servir les requêtes. Cela
couvre aussi une panne avant l’envoi. Aucun de ces états ne déclenche de
nouvel appel automatique. Sans clé native ni transaction distribuée, une
exécution exactement une fois est impossible à garantir.

Le futur orchestrateur doit conserver ses clés et références. Un HTTP 200
rejoué décrit le résultat de l’opération initiale et ne prolonge pas le hold.
La conservation du journal est sans expiration. Supprimer le volume efface
l’historique et les garanties associées.

## Vérification HTTP

Ce scénario Bash utilise `curl` et `jq`. Il vérifie la restitution des places
et conserve une référence à annuler si une étape échoue après une réservation.

```bash
set -euo pipefail
base=http://localhost:8083/v1
run=$(cat /proc/sys/kernel/random/uuid)
search() {
  curl -fsS -G "$base/offers" \
    --data-urlencode origin=Rabat --data-urlencode destination=Paris \
    --data-urlencode date=2026-11-15
}
hold() {
  curl -fsS -H "Idempotency-Key: air-smoke-$run-$1" \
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
test "$(hold 1 | jq -er .holdId)" = "$ref"
check_places "$((available - 1))"
printf 'Maintien %s\n' "$ref"
booking=$(curl -fsS -X POST "$base/holds/$ref/confirm" | jq -er .bookingRef)
test "$(curl -fsS -X POST -H "Idempotency-Key: $run-confirm" "$base/holds/$ref/confirm" | jq -er .bookingRef)" = "$booking"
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

response=$(curl -sS -w '\n%{http_code}' -H "Idempotency-Key: air-smoke-$run-excess" \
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
curl -i -H 'Content-Type: application/json' -H "Idempotency-Key: madrid-$(cat /proc/sys/kernel/random/uuid)" \
  -d '{"offerId":"AIR:AIR-CMN-MAD-1800","quantity":4}' "$base/holds"  # 409
curl -i "${query/2026-11-15/2026-11-31}"  # 400
docker compose stop air
curl -i "$query"  # 503
docker compose start air
curl --retry 20 --retry-delay 1 -fsS "$query" | jq .
```

Pour vérifier également huit appels concurrents, le stock et la persistance
après recréation du seul bridge, depuis la racine du dépôt de démonstration :

```bash
python3 integration/tests/verify-idempotency.py air --outage
```

L’option `--outage` suspend brièvement le conteneur air, vérifie le HTTP 503
sur cancel, puis reprend le partenaire.

## Traces et logs

Dans Jaeger, sélectionner le service `air-bridge`. Le journal H2 et les appels au partenaire apparaissent sous la requête HTTP. [Commandes de validation et corrélation des logs](../../docs/observability.md)
