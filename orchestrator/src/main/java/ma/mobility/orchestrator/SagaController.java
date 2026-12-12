package ma.mobility.orchestrator;

import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Contrat d'entrée de l'orchestrateur : docs/api/saga-v1.yaml. */
@RestController
class SagaController {
    private final SagaService sagas;

    SagaController(SagaService sagas) {
        this.sagas = sagas;
    }

    @PostMapping("/v1/sagas")
    ResponseEntity<SagaAccepted> start(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @RequestBody SagaRequest request) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new InvalidSagaRequestException("l'en-tête Idempotency-Key est obligatoire");
        }
        if (idempotencyKey.length() > 128) {
            throw new InvalidSagaRequestException("l'en-tête Idempotency-Key dépasse 128 caractères");
        }
        validate(request);
        SagaAccepted accepted = sagas.start(idempotencyKey, userId, request);
        return ResponseEntity.accepted()
            .location(URI.create("/v1/sagas/" + accepted.sagaId()))
            .body(accepted);
    }

    @GetMapping("/v1/sagas/{sagaId}")
    SagaStatusResponse get(@PathVariable String sagaId) {
        return sagas.find(sagaId);
    }

    static void validate(SagaRequest request) {
        if (request == null || request.offerIds() == null || request.offerIds().isEmpty()) {
            throw new InvalidSagaRequestException("offerIds doit être une liste non vide");
        }
        for (String id : request.offerIds()) {
            if (id == null || id.isBlank()) {
                throw new InvalidSagaRequestException("offerIds ne contient que des identifiants non vides");
            }
        }
        if (request.passengers() == null || request.passengers().isEmpty()) {
            throw new InvalidSagaRequestException("passengers doit être une liste non vide");
        }
        for (Passenger p : request.passengers()) {
            if (p == null || p.firstName() == null || p.firstName().isBlank()
                    || p.lastName() == null || p.lastName().isBlank()) {
                throw new InvalidSagaRequestException("chaque passager a un firstName et un lastName");
            }
        }
    }
}
