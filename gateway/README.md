# gateway

Porte d'entrée unique de la phase B (port hôte 8088). Elle vérifie l'identité du client, puis relaie la requête vers
le bon microservice. Les services ne sont plus appelés directement par les clients (leurs ports restent ouverts en
démonstration seulement, pour les captures et le débogage).

## Authentification

| Requête | Résultat |
|---|---|
| `POST /v1/auth/token` `{"username":"demo","password":"demo"}` | `200` `{"accessToken":"…","tokenType":"Bearer","expiresIn":900}` |
| mauvais identifiants | `401` `INVALID_CREDENTIALS` |
| corps absent ou illisible | `400` `INVALID_REQUEST` |
| toute autre route `/v1/**` sans jeton, ou avec un jeton expiré, falsifié, d'un autre émetteur | `401` `UNAUTHORIZED` |
| `GET /v1/health` | `200`, public |

Le jeton est un JWT signé HS256 (Spring Security, bibliothèque Nimbus), valable 15 minutes, avec `sub` (l'utilisateur),
`iss`, `iat`, `exp`. La gateway le vérifie à chaque requête, sans session ni base de données.

Le compte `demo` / `demo` et le secret de signature sont des valeurs de démonstration. Le secret vient de la variable
d'environnement `GATEWAY_AUTH_SECRET` (32 caractères au minimum, sinon la gateway refuse de démarrer) :

```bash
GATEWAY_AUTH_SECRET="un-secret-long-et-aleatoire-0123456789" docker compose up -d gateway
```

## Routes relayées

| Préfixe | Service | Adresse dans le compose |
|---|---|---|
| `/v1/quotes` | pricing-service | `http://pricing-service:8080` |
| `/v1/dossiers` | booking-service | `http://booking-service:8080` |
| `/v1/notifications` | notification-service | `http://notification-service:8080` |
| `/v1/offers`, `/v1/holds` | carsharing-service | `http://carsharing-service:8080` |
| `/v1/sagas` | orchestrateur (personne C) | `http://orchestrator:8080` (`GATEWAY_UPSTREAMS_ORCHESTRATOR`) |

La recherche (`/v1/search`) interroge en plus `rail-bridge` et `air-bridge` (`http://rail-bridge:8080`,
`http://air-bridge:8080`, variables `GATEWAY_UPSTREAMS_RAIL` et `GATEWAY_UPSTREAMS_AIR`).

Les méthodes `GET`, `POST`, `PUT` et `DELETE` sont relayées avec leur corps et leur requête (query string). La réponse
du service revient telle quelle : statut (201, 409…), `Location`, corps.

- `Authorization` n'est **pas** transmis : les services n'ont pas à connaître le jeton. La gateway ajoute
  `X-User-Id: <sub>`.
- `Content-Type`, `Accept`, `Accept-Language` et `Idempotency-Key` sont transmis.
- Le traçage continue : l'agent OpenTelemetry de la gateway transmet `traceparent`, donc l'appel apparaît dans Jaeger
  sous `gateway` puis sous le service.

## Réservation : `POST /v1/bookings`

La gateway valide la demande (en-tête `Idempotency-Key` obligatoire ; `offerIds` et `passengers` non vides, chaque
passager avec `firstName` et `lastName`), puis la relaie à l'orchestrateur sur `POST /v1/sagas`. Le suivi se fait par
`GET /v1/sagas/{id}`. Le contrat complet est dans [`docs/api/saga-v1.yaml`](../docs/api/saga-v1.yaml).

| Cas | Réponse |
|---|---|
| demande invalide | `400` `INVALID_REQUEST`, l'orchestrateur n'est pas appelé |
| demande valide | la réponse de l'orchestrateur, attendue `202` `{"sagaId":"…"}` |
| orchestrateur arrêté ou lent | `502` `UPSTREAM_UNAVAILABLE` ou `504` `UPSTREAM_TIMEOUT` |

## Recherche multimodale : `GET /v1/search`

```bash
curl -s -H "Authorization: Bearer $TOKEN" \
  "http://localhost:8088/v1/search?origin=Casablanca&destination=Rabat&date=2026-11-15"
```

Paramètres : `origin`, `destination`, `date` (AAAA-MM-JJ), et `modes` facultatif (`RAIL,AIR,CAR`, tous par défaut).
La gateway interroge **en parallèle** le rail (par `rail-bridge`), l'air (par `air-bridge`) et l'autopartage
(`carsharing-service`), chacun avec un délai maximum de 3 s (`gateway.search-timeout`).

```json
{
  "offers": [ { "offerId": "RAIL:…", "mode": "RAIL", "priceMinor": 8000, "currency": "MAD", … } ],
  "unavailableModes": [ { "mode": "AIR", "reason": "TIMEOUT" } ],
  "complete": false
}
```

| Situation | Réponse |
|---|---|
| tous les fournisseurs répondent | `200`, `complete: true`, `unavailableModes` vide |
| un fournisseur tombe ou tarde | `200`, les autres offres, `complete: false`, le mode et la raison (`UNAVAILABLE`, `TIMEOUT`, `INVALID_RESPONSE`) |
| aucun des modes demandés ne répond | `503`, même corps, `offers` vide |
| paramètre absent ou invalide | `400` `INVALID_REQUEST`, aucun fournisseur appelé |

Les offres sont triées par heure de départ puis par prix. Un fournisseur qui renvoie un horaire sans fuseau est lu à
l'heure du Maroc.

**Couche anti-corruption.** La gateway ne recopie jamais la réponse d'un fournisseur : elle la lit en modèle canonique
(`Offer`), écarte les offres incohérentes (identifiant vide, mode qui n'est pas celui du fournisseur, prix ou stock
négatif) et réécrit elle-même le JSON. Aucun type CORBA ou SOAP ne sort : les bridges ont déjà fait la traduction.

## Pannes

| Cas | Réponse |
|---|---|
| service arrêté ou injoignable | `502` `UPSTREAM_UNAVAILABLE` |
| service qui répond après plus de 10 s | `504` `UPSTREAM_TIMEOUT` |
| aucun préfixe ne correspond | `404` `NOT_FOUND` |

Les délais (connexion 2 s, lecture 10 s) se règlent par `gateway.connect-timeout` et `gateway.read-timeout`.

## Tests (21)

`GatewayTest` lance la gateway contre un faux service HTTP et vérifie : refus sans jeton (le service n'est pas
appelé), mauvais identifiants, login valide puis relais, corps et `Idempotency-Key` transmis mais pas le jeton, statut
409 du service préservé, 502, 404, jetons expirés ou falsifiés. `TokenServiceTest` vérifie les champs du jeton et le
refus d'un secret trop court. `SearchTest` (10 tests, trois faux fournisseurs) vérifie la fusion triée des 3 modes,
le résultat partiel (503 d'un fournisseur, délai dépassé), l'appel en parallèle, les réponses invalides écartées, le
503 quand personne ne répond, le filtre `modes`, l'encodage des paramètres et le refus des paramètres invalides.

## Démonstration

```bash
bash demo/gateway-demo.sh
```
