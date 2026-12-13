package ma.mobility.orchestrator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import ma.mobility.canonical.ConfirmResponse;
import ma.mobility.canonical.HoldRequest;
import ma.mobility.canonical.HoldResponse;
import ma.mobility.canonical.TransportMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Implémentation HTTP des trois passerelles. Aucune politique de reprise ici : un appel, une réponse ou une
 * {@link UpstreamException}. Les reprises et la classification des erreurs relèvent de l'orchestrateur (étapes 7 et 9).
 */
@Component
class HttpUpstreams implements ProviderGateway, PricingGateway, BookingGateway {
    private static final Logger log = LoggerFactory.getLogger(HttpUpstreams.class);

    private final RestClient client;
    private final ObjectMapper mapper;
    private final CircuitBreakerRegistry breakers;
    private final Map<TransportMode, String> providers = new EnumMap<>(TransportMode.class);
    private final String pricingUrl;
    private final String bookingUrl;

    HttpUpstreams(ObjectMapper mapper,
                  @Value("${orchestrator.upstreams.rail}") String rail,
                  @Value("${orchestrator.upstreams.air}") String air,
                  @Value("${orchestrator.upstreams.carsharing}") String carsharing,
                  @Value("${orchestrator.upstreams.pricing}") String pricing,
                  @Value("${orchestrator.upstreams.booking}") String booking,
                  @Value("${orchestrator.http.connect-timeout-ms:2000}") long connectTimeoutMs,
                  @Value("${orchestrator.http.read-timeout-ms:15000}") long readTimeoutMs,
                  @Value("${orchestrator.circuit.window-size:10}") int windowSize,
                  @Value("${orchestrator.circuit.minimum-calls:5}") int minimumCalls,
                  @Value("${orchestrator.circuit.wait-open-ms:10000}") long waitOpenMs) {
        this.mapper = mapper;
        // Un circuit par service distant. Seules les pannes d'infrastructure (réseau, délai, 5xx) comptent : un refus
        // métier (409 NOT_AVAILABLE) ou une erreur de requête (4xx) ne mesure pas la santé du partenaire.
        this.breakers = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
            .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
            .slidingWindowSize(windowSize)
            .minimumNumberOfCalls(minimumCalls)
            .failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofMillis(waitOpenMs))
            .permittedNumberOfCallsInHalfOpenState(2)
            .recordException(HttpUpstreams::isInfrastructureFailure)
            .build());
        this.breakers.getEventPublisher().onEntryAdded(added -> added.getAddedEntry().getEventPublisher()
            .onStateTransition(change -> log.warn("Circuit {} : {}", change.getCircuitBreakerName(),
                change.getStateTransition())));
        this.providers.put(TransportMode.RAIL, rail);
        this.providers.put(TransportMode.AIR, air);
        this.providers.put(TransportMode.CAR, carsharing);
        this.pricingUrl = pricing;
        this.bookingUrl = booking;
        HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofMillis(connectTimeoutMs))
            .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    // ---- opérateurs

    @Override
    public String hold(TransportMode mode, String offerId, int quantity, String idempotencyKey) {
        HoldResponse response = call(mode.name(), "hold", () -> client.post()
            .uri(providers.get(mode) + "/v1/holds")
            .header("Idempotency-Key", idempotencyKey)
            .contentType(MediaType.APPLICATION_JSON)
            .body(new HoldRequest(offerId, quantity))
            .retrieve()
            .body(HoldResponse.class));
        if (response == null || response.holdId() == null || response.holdId().isBlank()) {
            throw new UpstreamException(mode.name(), "hold", 200, "EMPTY_RESPONSE", "holdId absent");
        }
        return response.holdId();
    }

    @Override
    public String confirm(TransportMode mode, String holdId, String idempotencyKey) {
        ConfirmResponse response = call(mode.name(), "confirm", () -> client.post()
            .uri(providers.get(mode) + "/v1/holds/{holdId}/confirm", holdId)
            .header("Idempotency-Key", idempotencyKey)
            .retrieve()
            .body(ConfirmResponse.class));
        if (response == null || response.bookingRef() == null || response.bookingRef().isBlank()) {
            throw new UpstreamException(mode.name(), "confirm", 200, "EMPTY_RESPONSE", "bookingRef absent");
        }
        return response.bookingRef();
    }

    @Override
    public void cancel(TransportMode mode, String reference) {
        call(mode.name(), "cancel", () -> client.post()
            .uri(providers.get(mode) + "/v1/bookings/{reference}/cancel", reference)
            .retrieve()
            .toBodilessEntity());
    }

    // ---- pricing

    public record QuoteRequestBody(List<QuoteLine> offers) {}

    public record QuoteResponseBody(long totalMinor) {}

    @Override
    public long quoteTotalMinor(List<QuoteLine> lines) {
        QuoteResponseBody response = call("PRICING", "quote", () -> client.post()
            .uri(pricingUrl + "/v1/quotes")
            .contentType(MediaType.APPLICATION_JSON)
            .body(new QuoteRequestBody(lines))
            .retrieve()
            .body(QuoteResponseBody.class));
        if (response == null) {
            throw new UpstreamException("PRICING", "quote", 200, "EMPTY_RESPONSE", "devis vide");
        }
        return response.totalMinor();
    }

    // ---- booking

    public record DossierBody(String sagaId, String status, long totalMinor, List<DossierLineView> lines) {}

    public record DossierCreated(String dossierId) {}

    @Override
    public String createDossier(String sagaId, String status, long totalMinor, List<DossierLineView> lines) {
        DossierCreated response = call("BOOKING", "createDossier", () -> client.post()
            .uri(bookingUrl + "/v1/dossiers")
            .contentType(MediaType.APPLICATION_JSON)
            .body(new DossierBody(sagaId, status, totalMinor, lines))
            .retrieve()
            .body(DossierCreated.class));
        if (response == null || response.dossierId() == null || response.dossierId().isBlank()) {
            throw new UpstreamException("BOOKING", "createDossier", 200, "EMPTY_RESPONSE", "dossierId absent");
        }
        return response.dossierId();
    }

    // ---- traduction des erreurs HTTP

    private <T> T call(String target, String operation, Supplier<T> action) {
        CircuitBreaker breaker = breakers.circuitBreaker(target);
        try {
            return breaker.executeSupplier(action);
        } catch (CallNotPermittedException open) {
            throw new UpstreamException(target, operation, 0, "CIRCUIT_OPEN", "circuit ouvert, appel différé");
        } catch (RestClientResponseException e) {
            throw new UpstreamException(target, operation, e.getStatusCode().value(), errorCode(e), null);
        } catch (ResourceAccessException e) {
            throw new UpstreamException(target, operation, 0, "UNREACHABLE", e.getMessage());
        }
    }

    private static boolean isInfrastructureFailure(Throwable error) {
        return error instanceof ResourceAccessException
            || (error instanceof RestClientResponseException response && response.getStatusCode().is5xxServerError());
    }

    private String errorCode(RestClientResponseException e) {
        try {
            JsonNode code = mapper.readTree(e.getResponseBodyAsString()).get("code");
            if (code != null && code.isTextual() && !code.asText().isBlank()) {
                return code.asText();
            }
        } catch (Exception ignored) {
            // corps absent ou illisible : on retombe sur le code HTTP
        }
        return "HTTP_" + e.getStatusCode().value();
    }
}
