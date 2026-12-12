# orchestrator

Orchestrateur de saga de réservation multimodale (phase C). Contrat d'entrée : [saga-v1.yaml](../docs/api/saga-v1.yaml).

| Étape | État |
|---|---|
| 3. Squelette : `POST /v1/sagas` (202, idempotent), `GET /v1/sagas/{id}` | fait |
| 4. Persistance JPA (H2 fichier), idempotence sous concurrence | fait ; la reprise des sagas inachevées au démarrage s'ajoute à l'étape 5 |
| 5. Chemin nominal : devis, holds, confirms, dossier (`SagaRunner`) | fait ; un échec arrête la saga en FAILED, sans compensation |
| 6. Événements (outbox) : SagaStarted, StepCompleted, StepFailed | fait |
| 7. Compensation | à faire |
| 8. Échec forcé de démonstration | à faire |
| 9. Résilience | à faire |

Port hôte 8089, adresse Docker `http://orchestrator:8080`.
