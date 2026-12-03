# carsharing-service

Microservice d'autopartage de la phase B. Il implémente nativement le contrat commun
[Provider v1](../../docs/api/provider-v1.yaml) avec le mode `CAR` : la saga le traite comme le rail et l'air.

| Opération | Requête | Résultat |
|---|---|---|
| Rechercher | `GET /v1/offers?origin&destination&date` | 200, liste d'`Offer` (`CAR:V1`, prix en centimes MAD) |
| Maintenir | `POST /v1/holds` + `Idempotency-Key` | 200, `holdId` ; 409 `NOT_AVAILABLE` si stock insuffisant |
| Confirmer | `POST /v1/holds/{holdId}/confirm` | 200, `bookingRef` ; 409 si expiré ou inconnu |
| Annuler | `POST /v1/bookings/{reference}/cancel` | 204 toujours, même rejoué ou inconnu |

## Règles métier

- Un hold retire du stock de façon atomique et expire après **10 minutes** (`carsharing.hold-ttl`). Les maintiens
  expirés sont libérés à chaque recherche, hold, confirm ou cancel, comme chez les partenaires fournis.
- Un `holdId` n'annule qu'un maintien actif ; après confirmation, seul le `bookingRef` annule la réservation.
- L'idempotence du hold (même clé, mêmes paramètres : même `holdId`) et du confirm réutilise le journal
  `bridge-idempotency` : les codes `IDEMPOTENCY_CONFLICT`, `REQUEST_IN_PROGRESS` et `OUTCOME_UNCERTAIN` sont donc
  identiques à ceux des ponts.
- Base H2 fichier propre au service (`/data/carsharing` dans le conteneur), jamais partagée.

## Données de départ (15 novembre 2026)

| Véhicule | Trajet | Départ | Prix | Stock |
|---|---|---|---|---|
| V1 | Casablanca vers Rabat | 08:00 | 120 MAD | 3 |
| V2 | Casablanca vers Rabat | 14:00 | 95 MAD | 2 |
| V3 | Rabat vers Casablanca | 18:00 | 100 MAD | 2 |
| V4 | Casablanca vers Marrakech | 09:00 | 250 MAD | 2 |
| V5 | Rabat vers Tanger | 10:00 | 220 MAD | 1 |

## Lancer et tester

```bash
mvn -pl services/carsharing-service -am verify
docker compose up --build -d carsharing-service
curl "http://localhost:8084/v1/offers?origin=Casablanca&destination=Rabat&date=2026-11-15"
```

Port hôte : 8084 (8080 dans le conteneur).
