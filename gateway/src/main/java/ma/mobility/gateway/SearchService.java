package ma.mobility.gateway;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import ma.mobility.canonical.Offer;
import ma.mobility.canonical.TransportMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Recherche multimodale : interroge en parallèle les fournisseurs (rail et air par leur bridge, autopartage par son
 * service), chacun avec un délai maximum, et fusionne les offres. Un fournisseur en panne ne fait pas échouer la
 * recherche : il est listé dans {@code unavailableModes} et les autres offres sont renvoyées.
 *
 * <p>Couche anti-corruption : la gateway ne recopie jamais la réponse d'un fournisseur. Elle la lit en modèle
 * canonique ({@link Offer}), écarte ce qui est invalide et réécrit elle-même le JSON. Les bridges ont déjà
 * traduit CORBA et SOAP ; rien de leur format ne sort d'ici.
 */
@Service
class SearchService {
    private static final Logger log = LoggerFactory.getLogger(SearchService.class);
    private static final ZoneId LOCAL_ZONE = ZoneId.of("Africa/Casablanca");
    private static final Duration GUARD_MARGIN = Duration.ofSeconds(1);

    enum Reason { TIMEOUT, UNAVAILABLE, INVALID_RESPONSE }

    record Unavailable(TransportMode mode, Reason reason) {}

    record SearchResponse(List<Offer> offers, List<Unavailable> unavailableModes, boolean complete) {}

    private record Provider(TransportMode mode, String service, String baseUrl) {}

    private record Outcome(TransportMode mode, List<Offer> offers, Reason failure) {}

    private record Raw(int status, byte[] body) {}

    private final Map<TransportMode, Provider> providers = new EnumMap<>(TransportMode.class);
    private final RestClient client;
    private final ObjectMapper mapper;
    private final Duration guard;
    private final ExecutorService executor;

    SearchService(GatewayProperties properties, ObjectMapper mapper) {
        GatewayProperties.Upstreams up = properties.getUpstreams();
        providers.put(TransportMode.RAIL, new Provider(TransportMode.RAIL, "rail-bridge", trim(up.getRail())));
        providers.put(TransportMode.AIR, new Provider(TransportMode.AIR, "air-bridge", trim(up.getAir())));
        providers.put(TransportMode.CAR, new Provider(TransportMode.CAR, "carsharing", trim(up.getCarsharing())));
        this.mapper = mapper;
        this.client = ProxyService.buildClient(properties.getConnectTimeout(), properties.getSearchTimeout());
        this.guard = properties.getSearchTimeout().plus(GUARD_MARGIN);
        AtomicInteger counter = new AtomicInteger();
        this.executor = Executors.newFixedThreadPool(6, task -> {
            Thread thread = new Thread(task, "search-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    SearchResponse search(String origin, String destination, String date, Set<TransportMode> modes) {
        List<CompletableFuture<Outcome>> futures = new ArrayList<>();
        for (TransportMode mode : modes) {
            Provider provider = providers.get(mode);
            futures.add(CompletableFuture
                .supplyAsync(() -> query(provider, origin, destination, date), executor)
                .exceptionally(e -> new Outcome(mode, List.of(), Reason.UNAVAILABLE))
                .completeOnTimeout(new Outcome(mode, List.of(), Reason.TIMEOUT), guard.toMillis(), TimeUnit.MILLISECONDS));
        }
        List<Offer> offers = new ArrayList<>();
        List<Unavailable> unavailable = new ArrayList<>();
        for (CompletableFuture<Outcome> future : futures) {
            Outcome outcome = future.join();
            if (outcome.failure() == null) {
                offers.addAll(outcome.offers());
            } else {
                unavailable.add(new Unavailable(outcome.mode(), outcome.failure()));
            }
        }
        offers.sort(Comparator.comparing(SearchService::departureInstant).thenComparingLong(Offer::priceMinor));
        return new SearchResponse(offers, unavailable, unavailable.isEmpty());
    }

    private Outcome query(Provider provider, String origin, String destination, String date) {
        URI uri = UriComponentsBuilder.fromUriString(provider.baseUrl() + "/v1/offers")
            .queryParam("origin", "{origin}")
            .queryParam("destination", "{destination}")
            .queryParam("date", "{date}")
            .encode()
            .buildAndExpand(Map.of("origin", origin, "destination", destination, "date", date))
            .toUri();
        long start = System.nanoTime();
        try {
            Raw raw = client.get().uri(uri).accept(MediaType.APPLICATION_JSON)
                .exchange((request, response) -> new Raw(response.getStatusCode().value(), response.getBody().readAllBytes()));
            if (raw.status() >= 500) {
                return failed(provider, Reason.UNAVAILABLE, "HTTP " + raw.status(), start);
            }
            if (raw.status() != 200) {
                return failed(provider, Reason.INVALID_RESPONSE, "HTTP " + raw.status(), start);
            }
            List<Offer> parsed = mapper.readValue(raw.body(), new TypeReference<List<Offer>>() {});
            if (parsed == null) {
                return failed(provider, Reason.INVALID_RESPONSE, "réponse vide", start);
            }
            List<Offer> kept = parsed.stream().filter(offer -> isValid(offer, provider.mode())).toList();
            if (kept.size() != parsed.size()) {
                log.warn("SEARCH {} : {} offre(s) invalide(s) écartée(s)", provider.service(), parsed.size() - kept.size());
            }
            log.info("SEARCH {} -> {} offre(s) {}ms", provider.service(), kept.size(), elapsedMillis(start));
            return new Outcome(provider.mode(), kept, null);
        } catch (ResourceAccessException e) {
            return failed(provider, ProxyService.isReadTimeout(e) ? Reason.TIMEOUT : Reason.UNAVAILABLE, e.getMessage(), start);
        } catch (IOException e) {
            return failed(provider, Reason.INVALID_RESPONSE, e.getMessage(), start);
        }
    }

    private static Outcome failed(Provider provider, Reason reason, String detail, long start) {
        log.warn("SEARCH {} -> indisponible ({}) {}ms : {}", provider.service(), reason, elapsedMillis(start), detail);
        return new Outcome(provider.mode(), List.of(), reason);
    }

    /** Une offre est gardée seulement si elle est cohérente avec le fournisseur interrogé. */
    static boolean isValid(Offer offer, TransportMode expected) {
        return offer != null
            && offer.offerId() != null && !offer.offerId().isBlank()
            && offer.mode() == expected
            && offer.priceMinor() >= 0
            && offer.available() >= 0;
    }

    /** Les horaires arrivent avec ou sans fuseau selon le fournisseur : sans fuseau, c'est l'heure du Maroc. */
    static Instant departureInstant(Offer offer) {
        String departure = offer.departure();
        if (departure == null) {
            return Instant.MAX;
        }
        try {
            return OffsetDateTime.parse(departure).toInstant();
        } catch (DateTimeParseException ignored) {
            // pas de fuseau : on essaie l'heure locale
        }
        try {
            return LocalDateTime.parse(departure).atZone(LOCAL_ZONE).toInstant();
        } catch (DateTimeParseException e) {
            return Instant.MAX;
        }
    }

    private static long elapsedMillis(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    private static String trim(String baseUrl) {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
