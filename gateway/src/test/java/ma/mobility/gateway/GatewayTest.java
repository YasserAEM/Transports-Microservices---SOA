package ma.mobility.gateway;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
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
import org.springframework.test.web.servlet.MvcResult;

/** La gateway face à un faux microservice (serveur HTTP du JDK) : jeton, relais, erreurs. */
@SpringBootTest(properties = {
    "gateway.auth.username=alice",
    "gateway.auth.password=wonderland",
    "gateway.auth.secret=test-secret-test-secret-test-secret-12345"})
@AutoConfigureMockMvc
class GatewayTest {
    private static final String SECRET = "test-secret-test-secret-test-secret-12345";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static HttpServer upstream;
    private static final AtomicInteger upstreamCalls = new AtomicInteger();

    @DynamicPropertySource
    static void upstreams(DynamicPropertyRegistry registry) throws IOException {
        if (upstream == null) {
            upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            upstream.createContext("/", GatewayTest::echo);
            upstream.start();
        }
        String stub = "http://127.0.0.1:" + upstream.getAddress().getPort();
        registry.add("gateway.upstreams.pricing", () -> stub);
        registry.add("gateway.upstreams.booking", () -> stub);
        registry.add("gateway.upstreams.carsharing", () -> stub);
        registry.add("gateway.upstreams.orchestrator", () -> stub);
        // Rien n'écoute sur le port 1 : le service « notification » est donc injoignable.
        registry.add("gateway.upstreams.notification", () -> "http://127.0.0.1:1");
    }

    @AfterAll
    static void stopUpstream() {
        upstream.stop(0);
    }

    /** Le faux service renvoie ce qu'il a reçu ; une saga « conflict » reçoit un 409, comme le vrai booking. */
    private static void echo(HttpExchange exchange) throws IOException {
        upstreamCalls.incrementAndGet();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, Object> seen = new LinkedHashMap<>();
        seen.put("method", exchange.getRequestMethod());
        seen.put("uri", exchange.getRequestURI().toString());
        seen.put("body", body);
        seen.put("user", exchange.getRequestHeaders().getFirst("X-User-Id"));
        seen.put("idempotencyKey", exchange.getRequestHeaders().getFirst("Idempotency-Key"));
        seen.put("authorization", exchange.getRequestHeaders().getFirst("Authorization"));
        byte[] bytes = JSON.writeValueAsBytes(seen);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.getResponseHeaders().set("Location", "/v1/dossiers/d-1");
        exchange.sendResponseHeaders(body.contains("conflict") ? 409 : 200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    @Autowired
    private MockMvc mvc;

    @BeforeEach
    void resetCalls() {
        upstreamCalls.set(0);
    }

    @Test
    void healthIsPublic() throws Exception {
        mvc.perform(get("/v1/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void requestWithoutTokenIsRejectedAndNeverReachesTheService() throws Exception {
        mvc.perform(get("/v1/quotes/q1"))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("WWW-Authenticate", "Bearer"))
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        org.junit.jupiter.api.Assertions.assertEquals(0, upstreamCalls.get());
    }

    @Test
    void wrongCredentialsAndMalformedLoginAreRefused() throws Exception {
        mvc.perform(login("alice", "nope"))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        mvc.perform(login("mallory", "wonderland"))
            .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        mvc.perform(post("/v1/auth/token").contentType("application/json").content("{\"username\":\"alice\"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(post("/v1/auth/token").contentType("application/json").content("pas du json"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void validLoginGivesATokenThatOpensTheRoutes() throws Exception {
        MvcResult result = mvc.perform(login("alice", "wonderland"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.expiresIn").value(900))
            .andReturn();
        String token = JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");

        mvc.perform(get("/v1/quotes/q1?extra=1").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.method").value("GET"))
            .andExpect(jsonPath("$.uri").value("/v1/quotes/q1?extra=1"))
            .andExpect(jsonPath("$.user").value("alice"));
    }

    @Test
    void bodyAndIdempotencyKeyAreForwardedButTheJwtIsNot() throws Exception {
        mvc.perform(post("/v1/dossiers").header("Authorization", "Bearer " + token(SECRET, Duration.ofMinutes(5)))
                .header("Idempotency-Key", "key-42").contentType("application/json").content("{\"sagaId\":\"s1\"}"))
            .andExpect(status().isOk())
            .andExpect(header().string("Location", "/v1/dossiers/d-1"))
            .andExpect(jsonPath("$.method").value("POST"))
            .andExpect(jsonPath("$.body").value("{\"sagaId\":\"s1\"}"))
            .andExpect(jsonPath("$.idempotencyKey").value("key-42"))
            .andExpect(jsonPath("$.authorization").value(nullValue()));
    }

    @Test
    void theServicesOwnStatusPassesThrough() throws Exception {
        mvc.perform(post("/v1/dossiers").header("Authorization", "Bearer " + token(SECRET, Duration.ofMinutes(5)))
                .contentType("application/json").content("{\"conflict\":true}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.method").value("POST"));
    }

    private static final String BOOKING =
        "{\"offerIds\":[\"o-1\"],\"passengers\":[{\"firstName\":\"Ada\",\"lastName\":\"Lovelace\"}]}";

    @Test
    void bookingIsRelayedToTheOrchestratorAsASaga() throws Exception {
        mvc.perform(post("/v1/bookings").header("Authorization", "Bearer " + token(SECRET, Duration.ofMinutes(5)))
                .header("Idempotency-Key", "k-1").contentType("application/json").content(BOOKING))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.method").value("POST"))
            .andExpect(jsonPath("$.uri").value("/v1/sagas"))
            .andExpect(jsonPath("$.body").value(BOOKING))
            .andExpect(jsonPath("$.idempotencyKey").value("k-1"))
            .andExpect(jsonPath("$.user").value("alice"));
    }

    @Test
    void sagaStatusIsRelayedToTheOrchestrator() throws Exception {
        mvc.perform(get("/v1/sagas/s-1").header("Authorization", "Bearer " + token(SECRET, Duration.ofMinutes(5))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.uri").value("/v1/sagas/s-1"));
    }

    @Test
    void invalidBookingIsRefusedBeforeReachingTheOrchestrator() throws Exception {
        String auth = "Bearer " + token(SECRET, Duration.ofMinutes(5));
        mvc.perform(post("/v1/bookings").header("Authorization", auth).contentType("application/json")
                .content(BOOKING)) // pas d'Idempotency-Key
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        for (String bad : new String[] {"{}", "{\"offerIds\":[],\"passengers\":[]}",
                "{\"offerIds\":[\"o-1\"],\"passengers\":[{\"firstName\":\"Ada\"}]}", "pas du json"}) {
            mvc.perform(post("/v1/bookings").header("Authorization", auth).header("Idempotency-Key", "k")
                    .contentType("application/json").content(bad))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        org.junit.jupiter.api.Assertions.assertEquals(0, upstreamCalls.get());
    }

    @Test
    void unreachableServiceGivesBadGateway() throws Exception {
        mvc.perform(get("/v1/notifications").header("Authorization", "Bearer " + token(SECRET, Duration.ofMinutes(5))))
            .andExpect(status().isBadGateway())
            .andExpect(jsonPath("$.code").value("UPSTREAM_UNAVAILABLE"))
            .andExpect(jsonPath("$.message").value(containsString("notification")));
    }

    @Test
    void unknownRouteIsNotFound() throws Exception {
        mvc.perform(get("/v1/nimporte-quoi").header("Authorization", "Bearer " + token(SECRET, Duration.ofMinutes(5))))
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void expiredAndForgedTokensAreRejected() throws Exception {
        String expired = token(SECRET, Duration.ofMinutes(-10));
        String forged = token("another-secret-another-secret-another-1", Duration.ofMinutes(5));
        for (String bad : new String[] {expired, forged, "pas.un.jeton"}) {
            mvc.perform(get("/v1/quotes/q1").header("Authorization", "Bearer " + bad))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        }
        org.junit.jupiter.api.Assertions.assertEquals(0, upstreamCalls.get());
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder login(
            String username, String password) {
        return post("/v1/auth/token").contentType("application/json")
            .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}");
    }

    /** Fabrique un jeton comme la gateway, avec la clé donnée et une durée qui peut être négative (déjà expiré). */
    private static String token(String secret, Duration validity) {
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(
            new ImmutableSecret<>(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256")));
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer("https://gateway.mobility.local").subject("alice")
            .issuedAt(now.minus(Duration.ofHours(1))).expiresAt(now.plus(validity)).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue();
    }
}
