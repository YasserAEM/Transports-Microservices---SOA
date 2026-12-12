package ma.mobility.orchestrator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import ma.mobility.canonical.TransportMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Teste la vraie traduction HTTP (codes d'erreur, en-têtes) et le circuit breaker contre un petit serveur local. */
class HttpUpstreamsTest {
    private HttpServer server;
    private final AtomicInteger hits = new AtomicInteger();
    private volatile int status = 200;
    private volatile String body = "{}";
    private volatile String lastIdempotencyKey;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            lastIdempotencyKey = exchange.getRequestHeaders().getFirst("Idempotency-Key");
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        try {
            server.stop(0);
        } catch (RuntimeException alreadyStopped) {
            // arrêté par le test
        }
    }

    private HttpUpstreams upstreams(int windowSize, int minimumCalls) {
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        return new HttpUpstreams(new ObjectMapper(), url, url, url, url, url, 1000, 2000, windowSize, minimumCalls,
            60000);
    }

    @Test
    void holdReturnsTheHoldIdAndSendsTheIdempotencyKey() {
        body = "{\"holdId\":\"H1\"}";

        String holdId = upstreams(10, 5).hold(TransportMode.RAIL, "RAIL:T1", 2, "saga-1:HOLD:RAIL:T1");

        assertEquals("H1", holdId);
        assertEquals("saga-1:HOLD:RAIL:T1", lastIdempotencyKey);
    }

    @Test
    void aBusinessRefusalKeepsItsContractCode() {
        status = 409;
        body = "{\"code\":\"NOT_AVAILABLE\",\"message\":\"complet\"}";

        UpstreamException refused = assertThrows(UpstreamException.class,
            () -> upstreams(10, 5).hold(TransportMode.AIR, "AIR:F1", 4, "k"));

        assertEquals(409, refused.status());
        assertEquals("NOT_AVAILABLE", refused.code());
    }

    @Test
    void aServerThatDoesNotAnswerIsReportedAsUnreachable() {
        HttpUpstreams upstreams = upstreams(10, 5);
        server.stop(0);

        UpstreamException down = assertThrows(UpstreamException.class,
            () -> upstreams.hold(TransportMode.RAIL, "RAIL:T1", 1, "k"));

        assertEquals(0, down.status());
        assertEquals("UNREACHABLE", down.code());
    }

    @Test
    void theCircuitOpensAfterRepeatedServerErrorsAndStopsCallingTheProvider() {
        status = 503;
        body = "{\"code\":\"PROVIDER_UNAVAILABLE\",\"message\":\"panne\"}";
        HttpUpstreams upstreams = upstreams(4, 4);
        for (int i = 0; i < 4; i++) {
            UpstreamException failure = assertThrows(UpstreamException.class,
                () -> upstreams.cancel(TransportMode.RAIL, "BR-1"));
            assertEquals("PROVIDER_UNAVAILABLE", failure.code());
        }

        UpstreamException open = assertThrows(UpstreamException.class,
            () -> upstreams.cancel(TransportMode.RAIL, "BR-1"));

        assertEquals("CIRCUIT_OPEN", open.code());
        assertEquals(4, hits.get());
    }

    @Test
    void businessRefusalsDoNotOpenTheCircuit() {
        status = 409;
        body = "{\"code\":\"NOT_AVAILABLE\",\"message\":\"complet\"}";
        HttpUpstreams upstreams = upstreams(4, 4);

        for (int i = 0; i < 8; i++) {
            UpstreamException refused = assertThrows(UpstreamException.class,
                () -> upstreams.hold(TransportMode.AIR, "AIR:F1", 4, "k"));
            assertEquals("NOT_AVAILABLE", refused.code());
        }

        assertEquals(8, hits.get());
    }
}
