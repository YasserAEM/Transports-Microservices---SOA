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

Les méthodes `GET`, `POST`, `PUT` et `DELETE` sont relayées avec leur corps et leur requête (query string). La réponse
du service revient telle quelle : statut (201, 409…), `Location`, corps.

- `Authorization` n'est **pas** transmis : les services n'ont pas à connaître le jeton. La gateway ajoute
  `X-User-Id: <sub>`.
- `Content-Type`, `Accept`, `Accept-Language` et `Idempotency-Key` sont transmis.
- Le traçage continue : l'agent OpenTelemetry de la gateway transmet `traceparent`, donc l'appel apparaît dans Jaeger
  sous `gateway` puis sous le service.

## Pannes

| Cas | Réponse |
|---|---|
| service arrêté ou injoignable | `502` `UPSTREAM_UNAVAILABLE` |
| service qui répond après plus de 10 s | `504` `UPSTREAM_TIMEOUT` |
| aucun préfixe ne correspond | `404` `NOT_FOUND` |

Les délais (connexion 2 s, lecture 10 s) se règlent par `gateway.connect-timeout` et `gateway.read-timeout`.

## Tests (11)

`GatewayTest` lance la gateway contre un faux service HTTP et vérifie : refus sans jeton (le service n'est pas
appelé), mauvais identifiants, login valide puis relais, corps et `Idempotency-Key` transmis mais pas le jeton, statut
409 du service préservé, 502, 404, jetons expirés ou falsifiés. `TokenServiceTest` vérifie les champs du jeton et le
refus d'un secret trop court.

## Démonstration

```bash
bash demo/gateway-demo.sh
```
