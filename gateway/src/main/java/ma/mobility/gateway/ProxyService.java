package ma.mobility.gateway;

import java.net.URI;
import java.time.Duration;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/** Relaie une requête vers le microservice choisi et renvoie sa réponse telle quelle, statut compris. */
@Service
class ProxyService {
    private static final Logger log = LoggerFactory.getLogger(ProxyService.class);

    /** En-têtes du client transmis au service. `Authorization` n'en fait volontairement pas partie. */
    private static final List<String> FORWARDED_REQUEST_HEADERS =
        List.of(HttpHeaders.CONTENT_TYPE, HttpHeaders.ACCEPT, HttpHeaders.ACCEPT_LANGUAGE, "Idempotency-Key");

    private static final Set<String> HOP_BY_HOP = Set.of(
        "connection", "keep-alive", "transfer-encoding", "content-length", "te", "trailer", "upgrade", "date");

    static final String USER_HEADER = "X-User-Id";

    private final RestClient client;

    ProxyService(GatewayProperties properties) {
        this.client = buildClient(properties.getConnectTimeout(), properties.getReadTimeout());
    }

    /** Client HTTP/1.1 avec délai de connexion et délai de réponse : un service lent ne bloque jamais la gateway. */
    static RestClient buildClient(Duration connectTimeout, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(connectTimeout)
            .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(readTimeout);
        return RestClient.builder().requestFactory(factory).build();
    }

    ResponseEntity<byte[]> forward(Route route, HttpMethod method, String pathAndQuery, HttpHeaders incoming,
                                   byte[] body, String user) {
        long start = System.nanoTime();
        URI target = URI.create(route.baseUrl() + pathAndQuery);
        try {
            RestClient.RequestBodySpec request = client.method(method).uri(target).headers(headers -> {
                for (String name : FORWARDED_REQUEST_HEADERS) {
                    List<String> values = incoming.get(name);
                    if (values != null) {
                        headers.addAll(name, values);
                    }
                }
                headers.set(USER_HEADER, user);
            });
            if (body != null && body.length > 0) {
                request.body(body);
            }
            ResponseEntity<byte[]> response = request.exchange((req, res) -> {
                HttpHeaders out = new HttpHeaders();
                res.getHeaders().forEach((name, values) -> {
                    if (!HOP_BY_HOP.contains(name.toLowerCase())) {
                        out.addAll(name, values);
                    }
                });
                return ResponseEntity.status(res.getStatusCode()).headers(out).body(res.getBody().readAllBytes());
            });
            log.info("GATEWAY {} {} -> {} {} {}ms user={}", method, pathAndQuery, route.service(),
                response.getStatusCode().value(), elapsedMillis(start), user);
            return response;
        } catch (ResourceAccessException e) {
            boolean timeout = isReadTimeout(e);
            log.warn("GATEWAY {} {} -> {} {} {}ms user={} ({})", method, pathAndQuery, route.service(),
                timeout ? "timeout" : "injoignable", elapsedMillis(start), user, e.getMessage());
            if (timeout) {
                throw new UpstreamException(HttpStatus.GATEWAY_TIMEOUT, "UPSTREAM_TIMEOUT",
                    "Le service " + route.service() + " n'a pas répondu à temps");
            }
            throw new UpstreamException(HttpStatus.BAD_GATEWAY, "UPSTREAM_UNAVAILABLE",
                "Le service " + route.service() + " est injoignable");
        }
    }

    /** Une connexion qui n'aboutit pas est « injoignable » ; seule une réponse trop lente est un « timeout ». */
    static boolean isReadTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof HttpConnectTimeoutException) {
                return false;
            }
            if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    private static long elapsedMillis(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
