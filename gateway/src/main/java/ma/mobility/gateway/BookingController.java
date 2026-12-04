package ma.mobility.gateway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.security.Principal;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * `POST /v1/bookings` : le client demande une réservation. La gateway vérifie la forme de la demande puis la relaie
 * à l'orchestrateur (`POST /v1/sagas`), qui répond `202` avec le `sagaId`. Le suivi se fait par `GET /v1/sagas/{id}`,
 * relayé tel quel par le proxy générique.
 */
@RestController
class BookingController {
    private final RouteTable routes;
    private final ProxyService proxy;
    private final ObjectMapper mapper;

    BookingController(RouteTable routes, ProxyService proxy, ObjectMapper mapper) {
        this.routes = routes;
        this.proxy = proxy;
        this.mapper = mapper;
    }

    @PostMapping("/v1/bookings")
    ResponseEntity<byte[]> book(@RequestBody byte[] body,
                                @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                @RequestHeader(value = HttpHeaders.CONTENT_TYPE, required = false) String contentType,
                                Principal principal) throws IOException {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new InvalidRequestException("l'en-tête Idempotency-Key est obligatoire");
        }
        try {
            validate(mapper.readTree(body));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new InvalidRequestException("corps de requête illisible");
        }

        HttpHeaders incoming = new HttpHeaders();
        incoming.add("Idempotency-Key", idempotencyKey);
        incoming.add(HttpHeaders.CONTENT_TYPE, contentType == null ? "application/json" : contentType);
        return proxy.forward(routes.sagas(), HttpMethod.POST, "/v1/sagas", incoming, body, principal.getName());
    }

    static void validate(JsonNode request) {
        JsonNode offerIds = request.get("offerIds");
        if (offerIds == null || !offerIds.isArray() || offerIds.isEmpty()) {
            throw new InvalidRequestException("offerIds doit être une liste non vide");
        }
        for (JsonNode id : offerIds) {
            if (!id.isTextual() || id.asText().isBlank()) {
                throw new InvalidRequestException("offerIds ne contient que des identifiants non vides");
            }
        }
        JsonNode passengers = request.get("passengers");
        if (passengers == null || !passengers.isArray() || passengers.isEmpty()) {
            throw new InvalidRequestException("passengers doit être une liste non vide");
        }
        for (JsonNode passenger : passengers) {
            if (!passenger.hasNonNull("firstName") || passenger.get("firstName").asText().isBlank()
                    || !passenger.hasNonNull("lastName") || passenger.get("lastName").asText().isBlank()) {
                throw new InvalidRequestException("chaque passager a un firstName et un lastName");
            }
        }
    }
}
