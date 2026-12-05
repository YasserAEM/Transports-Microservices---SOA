# orchestrator

Orchestrateur de saga de réservation multimodale (phase C). Contrat d'entrée : [saga-v1.yaml](../docs/api/saga-v1.yaml).

| Étape | État |
|---|---|
| 3. Squelette : `POST /v1/sagas` (202, idempotent), `GET /v1/sagas/{id}` | fait, sagas en mémoire |
| 4. Persistance JPA, reprise au démarrage | à faire |
| 5. Chemin nominal : devis, holds, confirms, dossier | à faire |
| 6. Événements (outbox) | à faire |
| 7. Compensation | à faire |
| 8. Échec forcé de démonstration | à faire |
| 9. Résilience | à faire |

Port hôte 8089, adresse Docker `http://orchestrator:8080`.
