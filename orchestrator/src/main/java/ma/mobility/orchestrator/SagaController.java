package ma.mobility.orchestrator;

import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
    private static final Logger log = LoggerFactory.getLogger(SagaController.class);
    /** Limite du pricing-service (une ligne de devis ne dépasse pas 9 unités) : refusée tôt, avec un 400 clair. */
    static final int MAX_PASSENGERS = 9;

    private final SagaService sagas;
    private final DemoMode demo;

    SagaController(SagaService sagas, DemoMode demo) {
        this.sagas = sagas;
        this.demo = demo;
    }

    @PostMapping("/v1/sagas")
    ResponseEntity<SagaAccepted> start(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @RequestHeader(value = DemoMode.HEADER, required = false) String demoFailAt,
            @RequestBody SagaRequest request) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new InvalidSagaRequestException("l'en-tête Idempotency-Key est obligatoire");
        }
        if (idempotencyKey.length() > 128) {
            throw new InvalidSagaRequestException("l'en-tête Idempotency-Key dépasse 128 caractères");
        }
        validate(request);
        String failAt = demoFailAt == null || demoFailAt.isBlank() ? null : demoFailAt.trim();
        if (failAt != null && !demo.enabled()) {
            log.warn("En-tête {} ignoré : le profil Spring demo n'est pas actif", DemoMode.HEADER);
            failAt = null;
        }
        if (failAt != null && !DemoMode.isValid(failAt)) {
            throw new InvalidSagaRequestException(DemoMode.HEADER + " doit valoir HOLD_ ou CONFIRM_ suivi de RAIL, AIR ou CAR");
        }
        SagaAccepted accepted = sagas.start(idempotencyKey, userId, failAt, request);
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
        if (request.passengers().size() > MAX_PASSENGERS) {
            throw new InvalidSagaRequestException("au plus " + MAX_PASSENGERS + " passagers par réservation");
        }
        for (Passenger p : request.passengers()) {
            if (p == null || p.firstName() == null || p.firstName().isBlank()
                    || p.lastName() == null || p.lastName().isBlank()) {
                throw new InvalidSagaRequestException("chaque passager a un firstName et un lastName");
            }
        }
    }
}
