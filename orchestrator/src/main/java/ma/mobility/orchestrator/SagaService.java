package ma.mobility.orchestrator;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * SQUELETTE (étape 3) : les sagas vivent en mémoire et restent PENDING. Elles sont remplacées à l'étape 4 par une
 * persistance JPA, puis à l'étape 5 par l'exécution réelle (devis, holds, confirms, dossier).
 * Ce qui est déjà définitif : le comportement idempotent de {@code POST /v1/sagas}.
 */
@Service
class SagaService {
    private final Map<String, StoredSaga> byKey = new HashMap<>();
    private final Map<String, SagaStatusResponse> byId = new HashMap<>();

    synchronized SagaAccepted start(String idempotencyKey, SagaRequest request) {
        String fingerprint = request.toString();
        StoredSaga existing = byKey.get(idempotencyKey);
        if (existing != null) {
            if (!existing.fingerprint().equals(fingerprint)) {
                throw new SagaConflictException("Cette Idempotency-Key a déjà servi pour une demande différente");
            }
            return new SagaAccepted(existing.sagaId());
        }
        String sagaId = "saga-" + UUID.randomUUID();
        byKey.put(idempotencyKey, new StoredSaga(sagaId, fingerprint));
        byId.put(sagaId, new SagaStatusResponse(sagaId, SagaStatus.PENDING, null, null));
        return new SagaAccepted(sagaId);
    }

    synchronized SagaStatusResponse find(String sagaId) {
        SagaStatusResponse saga = byId.get(sagaId);
        if (saga == null) {
            throw new SagaNotFoundException(sagaId);
        }
        return saga;
    }

    private record StoredSaga(String sagaId, String fingerprint) {}
}
