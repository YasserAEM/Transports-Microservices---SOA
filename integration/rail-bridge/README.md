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

## Journal des opérations

Une instance du bridge possède une base H2 embarquée. En local, le fichier est
`./data/rail.mv.db`. Compose configure `SPRING_DATASOURCE_URL` et monte le
volume nommé `rail-requests` sous `/data`. Les commits H2 utilisent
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
base=http://localhost:8082/v1
run=$(cat /proc/sys/kernel/random/uuid)
search() {
  curl -fsS -G "$base/offers" \
    --data-urlencode origin=Casablanca --data-urlencode destination=Rabat \
    --data-urlencode date=2026-11-15
}
hold() {
  curl -fsS -H "Idempotency-Key: rail-smoke-$run-$1" \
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
test "$(hold 1 | jq -er .holdId)" = "$ref"
printf 'Maintien %s\n' "$ref"
booking=$(curl -fsS -X POST "$base/holds/$ref/confirm" | jq -er .bookingRef)
test "$(curl -fsS -X POST -H "Idempotency-Key: $run-confirm" "$base/holds/$ref/confirm" | jq -er .bookingRef)" = "$booking"
ref=$booking
printf 'Réservation %s\n' "$ref"
cancel "$ref"
cancel "$ref"
ref=

ref=$(hold 2 | jq -er .holdId)
cancel "$ref"
ref=

response=$(curl -sS -w '\n%{http_code}' -H "Idempotency-Key: rail-smoke-$run-excess" \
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

Pour vérifier également huit appels concurrents, le stock et la persistance
après recréation du seul bridge, depuis la racine du dépôt de démonstration :

```bash
python3 integration/tests/verify-idempotency.py rail --outage
```

L’option `--outage` suspend brièvement le conteneur rail, vérifie le HTTP 503
sur cancel, puis reprend le partenaire.

## Traces et logs

Dans Jaeger, sélectionner le service `rail-bridge`. Le journal H2 et les appels au partenaire apparaissent sous la requête HTTP. [Commandes de validation et corrélation des logs](../../docs/observability.md)
