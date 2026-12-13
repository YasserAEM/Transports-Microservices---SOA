# orchestrator

Orchestrateur de saga de réservation multimodale (phase C). Contrat d'entrée : [saga-v1.yaml](../docs/api/saga-v1.yaml).

| Étape | État |
|---|---|
| 3. Squelette : `POST /v1/sagas` (202, idempotent), `GET /v1/sagas/{id}` | fait |
| 4. Persistance JPA (H2 fichier), idempotence sous concurrence | fait ; la reprise des sagas inachevées au démarrage s'ajoute à l'étape 5 |
| 5. Chemin nominal : devis, holds, confirms, dossier (`SagaRunner`) | fait |
| 6. Événements (outbox) : SagaStarted, StepCompleted, StepFailed | fait |
| 7. Compensation : annulation en ordre inverse, reprises, dossier CANCELLED | fait |
| 8. Échec forcé de démonstration (`X-Demo-Fail-At`, profil `demo`) | fait |
| 9. Résilience : reprises bornées par classe d'erreur, circuit breaker par service | fait |
| 10. Finalisation : ADR 007 et 008, rapport, `demo/verify-phase-c.sh` | fait |

Port hôte 8089, adresse Docker `http://orchestrator:8080`.
