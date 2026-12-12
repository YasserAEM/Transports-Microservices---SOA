package ma.mobility.orchestrator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Les sagas sont persistées, puis confiées au {@link SagaRunner} (exécution en arrière-plan). Pas de @Transactional ici volontairement : si deux requêtes identiques arrivent ensemble, la
 * contrainte d'unicité fait échouer l'une des deux insertions, et on relit alors la saga déjà créée.
 */
@Service
class SagaService {
    private final SagaRepository sagas;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final SagaRunner runner;
    private final SagaCreator creator;

    SagaService(SagaRepository sagas, ObjectMapper mapper, Clock clock, SagaRunner runner, SagaCreator creator) {
        this.sagas = sagas;
        this.mapper = mapper;
        this.clock = clock;
        this.runner = runner;
        this.creator = creator;
    }

    SagaAccepted start(String idempotencyKey, String userId, String demoFailAt, SagaRequest request) {
        String json = toJson(request);
        String hash = sha256(json);
        SagaInstance saga = sagas.findByIdempotencyKey(idempotencyKey).orElse(null);
        boolean created = false;
        if (saga == null) {
            try {
                saga = creator.create(new SagaInstance("saga-" + UUID.randomUUID(), idempotencyKey, hash, json,
                    userId, demoFailAt, clock.instant()), request.offerIds());
                created = true;
            } catch (DataIntegrityViolationException race) {
                saga = sagas.findByIdempotencyKey(idempotencyKey).orElseThrow(() -> race);
            }
        }
        if (!saga.requestHash().equals(hash)) {
            throw new SagaConflictException("Cette Idempotency-Key a déjà servi pour une demande différente");
        }
        if (created) {
            runner.submit(saga.sagaId());
        }
        return new SagaAccepted(saga.sagaId());
    }

    SagaStatusResponse find(String sagaId) {
        return sagas.findById(sagaId)
            .map(SagaInstance::toResponse)
            .orElseThrow(() -> new SagaNotFoundException(sagaId));
    }

    private String toJson(SagaRequest request) {
        try {
            return mapper.writeValueAsString(request);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Demande non sérialisable", e);
        }
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
