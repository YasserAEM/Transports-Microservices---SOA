# pricing-service

Microservice de tarification de la phase B. Il calcule un devis à partir des offres retenues (rail, air, autopartage)
et garde l'historique des devis dans sa propre base H2 (`/data/pricing` dans le conteneur).

| Opération | Requête | Résultat |
|---|---|---|
| Créer un devis | `POST /v1/quotes` | 200, devis figé avec `quoteId` |
| Relire un devis | `GET /v1/quotes/{quoteId}` | 200, ou 404 `NOT_FOUND` |

Corps de `POST /v1/quotes` :

```json
{"offers":[{"offerId":"RAIL:T1","mode":"RAIL","priceMinor":20000,"quantity":1},
           {"offerId":"AIR:F1","mode":"AIR","priceMinor":50000,"quantity":1}]}
```

## Règles de calcul (montants en centimes MAD)

- sous-total = somme de `priceMinor x quantity` ;
- frais fixes **par ligne** (pas par place) : rail 800, air 1500, autopartage 500 (`pricing.fee.*`) ;
- remise multimodale : 5 % du sous-total, frais exclus, dès 2 modes différents (`pricing.multimodal-discount-percent`,
  `pricing.multimodal-min-modes`), arrondie à la demi-unité supérieure ;
- total = sous-total + frais - remise.

Exemple ci-dessus : sous-total 70000, frais 2300, remise 3500, total 68800.

## Validation (400 `INVALID_REQUEST`)

Liste vide ou de plus de 20 offres, `offerId` qui ne commence pas par `<MODE>:`, mode inconnu, prix négatif ou absent,
quantité hors de 1 à 9 ou non entière, `offerId` en double. Les nombres décimaux ne sont jamais acceptés pour un entier.
Base indisponible : 503 `PRICING_UNAVAILABLE`.

## Lancer et tester

```bash
mvn -pl services/pricing-service -am verify
docker compose up --build -d pricing-service
curl -s -X POST http://localhost:8085/v1/quotes -H 'Content-Type: application/json' \
  -d '{"offers":[{"offerId":"CAR:V1","mode":"CAR","priceMinor":12000,"quantity":2}]}'
```
