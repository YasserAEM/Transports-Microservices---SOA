package ma.mobility.gateway;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** La recherche agrégée face à trois faux fournisseurs (rail, air, autopartage) qu'on peut faire tomber ou ralentir. */
@SpringBootTest(properties = {
    "gateway.auth.secret=search-secret-search-secret-search-123",
    "gateway.search-timeout=1s"})
@AutoConfigureMockMvc
class SearchTest {
    private static final String SECRET = "search-secret-search-secret-search-123";
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Un faux fournisseur : réponse, statut et lenteur réglables, et trace de ce qu'il a reçu. */
    static final class Stub {
        final HttpServer server;
        final AtomicInteger calls = new AtomicInteger();
        volatile int status;
        volatile String body;
        volatile long delayMillis;
        volatile String lastQuery;

        Stub() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            // Plusieurs fils : une réponse lente ne doit pas bloquer les appels suivants des autres tests.
            server.setExecutor(Executors.newCachedThreadPool());
            server.createContext("/v1/offers", this::handle);
            server.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        private void handle(HttpExchange exchange) throws IOException {
            calls.incrementAndGet();
            lastQuery = exchange.getRequestURI().getRawQuery();
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        }
    }

    private static Stub rail;
    private static Stub air;
    private static Stub car;

    @DynamicPropertySource
    static void providers(DynamicPropertyRegistry registry) throws IOException {
        if (rail == null) {
            rail = new Stub();
            air = new Stub();
            car = new Stub();
        }
        registry.add("gateway.upstreams.rail", rail::url);
        registry.add("gateway.upstreams.air", air::url);
        registry.add("gateway.upstreams.carsharing", car::url);
    }

    @AfterAll
    static void stop() {
        for (Stub stub : List.of(rail, air, car)) {
            stub.server.stop(0);
        }
    }

    @Autowired
    private MockMvc mvc;

    @BeforeEach
    void healthyProviders() throws Exception {
        // Horaires volontairement mélangés : rail sans fuseau, air en UTC, autopartage avec décalage.
        reset(rail, offers(offer("RAIL", "RAIL:T1", "2026-11-15T06:00:00", 8000)));
        reset(air, offers(offer("AIR", "AIR:F1", "2026-11-15T09:00:00Z", 160000)));
        reset(car, offers(offer("CAR", "CAR:V1", "2026-11-15T12:00:00+01:00", 12000)));
    }

    @Test
    void mergesTheThreeModesInDepartureOrder() throws Exception {
        mvc.perform(search("Casablanca", "Rabat", "2026-11-15"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.complete").value(true))
            .andExpect(jsonPath("$.unavailableModes", hasSize(0)))
            .andExpect(jsonPath("$.offers", hasSize(3)))
            .andExpect(jsonPath("$.offers[0].offerId").value("RAIL:T1"))
            .andExpect(jsonPath("$.offers[1].offerId").value("AIR:F1"))
            .andExpect(jsonPath("$.offers[2].offerId").value("CAR:V1"))
            .andExpect(jsonPath("$.offers[2].priceMinor").value(12000));
    }

    @Test
    void aProviderThatIsDownGivesAPartialResult() throws Exception {
        air.status = 503;
        air.body = "{\"code\":\"UNAVAILABLE\",\"message\":\"SOAP down\"}";

        mvc.perform(search("Casablanca", "Rabat", "2026-11-15"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.complete").value(false))
            .andExpect(jsonPath("$.offers", hasSize(2)))
            .andExpect(jsonPath("$.unavailableModes", hasSize(1)))
            .andExpect(jsonPath("$.unavailableModes[0].mode").value("AIR"))
            .andExpect(jsonPath("$.unavailableModes[0].reason").value("UNAVAILABLE"));
    }

    @Test
    void aSlowProviderTimesOutWithoutSlowingTheOthersDown() throws Exception {
        air.delayMillis = 5000;

        long start = System.nanoTime();
        mvc.perform(search("Casablanca", "Rabat", "2026-11-15"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.offers", hasSize(2)))
            .andExpect(jsonPath("$.unavailableModes[0].mode").value("AIR"))
            .andExpect(jsonPath("$.unavailableModes[0].reason").value("TIMEOUT"));
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
        // Le délai est de 1 s : bien moins que les 5 s du fournisseur lent.
        assertTrue(elapsedMillis < 3000, "la recherche a duré " + elapsedMillis + " ms");
    }

    @Test
    void providersAreQueriedInParallel() throws Exception {
        rail.delayMillis = 400;
        air.delayMillis = 400;
        car.delayMillis = 400;

        long start = System.nanoTime();
        mvc.perform(search("Casablanca", "Rabat", "2026-11-15"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.offers", hasSize(3)));
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
        // En série cela prendrait au moins 1200 ms.
        assertTrue(elapsedMillis < 1100, "la recherche a duré " + elapsedMillis + " ms");
    }

    @Test
    void garbageAndForeignOffersNeverReachTheClient() throws Exception {
        rail.body = "ceci n'est pas du json";
        air.body = offers(offer("AIR", "AIR:F1", "2026-11-15T09:00:00Z", 160000),
            offer("RAIL", "RAIL:INTRUS", "2026-11-15T10:00:00Z", 5),
            offer("AIR", "AIR:NEGATIF", "2026-11-15T11:00:00Z", -1));

        mvc.perform(search("Casablanca", "Rabat", "2026-11-15"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.unavailableModes[0].mode").value("RAIL"))
            .andExpect(jsonPath("$.unavailableModes[0].reason").value("INVALID_RESPONSE"))
            .andExpect(jsonPath("$.offers", hasSize(2)))
            .andExpect(jsonPath("$.offers[0].offerId").value("AIR:F1"))
            .andExpect(jsonPath("$.offers[1].offerId").value("CAR:V1"));
    }

    @Test
    void whenNobodyAnswersTheStatusIs503() throws Exception {
        for (Stub stub : List.of(rail, air, car)) {
            stub.status = 500;
            stub.body = "{}";
        }
        mvc.perform(search("Casablanca", "Rabat", "2026-11-15"))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.offers", hasSize(0)))
            .andExpect(jsonPath("$.unavailableModes", hasSize(3)))
            .andExpect(jsonPath("$.complete").value(false));
    }

    @Test
    void modesParameterRestrictsWhoIsCalled() throws Exception {
        mvc.perform(search("Casablanca", "Rabat", "2026-11-15").param("modes", "rail, car"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.offers", hasSize(2)))
            .andExpect(jsonPath("$.complete").value(true));
        assertEquals(0, air.calls.get());
        assertEquals(1, rail.calls.get());
    }

    @Test
    void searchTermsAreEncodedTowardsTheProviders() throws Exception {
        mvc.perform(search("Fès", "Tanger & co", "2026-11-15")).andExpect(status().isOk());
        String query = rail.lastQuery;
        assertTrue(query.contains("origin=F%C3%A8s"), query);
        assertTrue(query.contains("destination=Tanger%20%26%20co"), query);
        assertEquals("Tanger & co", URLDecoder.decode(query.split("&")[1].substring("destination=".length()),
            StandardCharsets.UTF_8));
    }

    @Test
    void invalidParametersAreRejectedBeforeAnyProviderIsCalled() throws Exception {
        String[][] bad = {
            {"", "Rabat", "2026-11-15", null},
            {"Casablanca", "", "2026-11-15", null},
            {"Casablanca", "Rabat", "", null},
            {"Casablanca", "Rabat", "15/11/2026", null},
            {"Casablanca", "Rabat", "2026-13-45", null},
            {"Casablanca", "Rabat", "2026-11-15", "BOAT"}
        };
        for (String[] params : bad) {
            MockHttpServletRequestBuilder request = search(params[0], params[1], params[2]);
            if (params[3] != null) {
                request.param("modes", params[3]);
            }
            mvc.perform(request).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        assertEquals(0, rail.calls.get() + air.calls.get() + car.calls.get());
    }

    @Test
    void searchNeedsAToken() throws Exception {
        mvc.perform(get("/v1/search").param("origin", "a").param("destination", "b").param("date", "2026-11-15"))
            .andExpect(status().isUnauthorized());
        assertEquals(0, rail.calls.get());
    }

    private static MockHttpServletRequestBuilder search(String origin, String destination, String date) {
        return get("/v1/search").param("origin", origin).param("destination", destination).param("date", date)
            .header("Authorization", "Bearer " + token());
    }

    private static void reset(Stub stub, String body) {
        stub.status = 200;
        stub.body = body;
        stub.delayMillis = 0;
        stub.calls.set(0);
        stub.lastQuery = null;
    }

    private static Map<String, Object> offer(String mode, String id, String departure, long priceMinor) {
        Map<String, Object> offer = new LinkedHashMap<>();
        offer.put("offerId", id);
        offer.put("mode", mode);
        offer.put("providerRef", id.substring(id.indexOf(':') + 1));
        offer.put("origin", "Casablanca");
        offer.put("destination", "Rabat");
        offer.put("departure", departure);
        offer.put("arrival", departure);
        offer.put("priceMinor", priceMinor);
        offer.put("currency", "MAD");
        offer.put("available", 10);
        return offer;
    }

    @SafeVarargs
    private static String offers(Map<String, Object>... offers) throws IOException {
        return JSON.writeValueAsString(offers);
    }

    private static String token() {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(
            new ImmutableSecret<>(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256")));
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer("https://gateway.mobility.local").subject("alice")
            .issuedAt(now).expiresAt(now.plus(Duration.ofMinutes(5))).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue();
    }
}
