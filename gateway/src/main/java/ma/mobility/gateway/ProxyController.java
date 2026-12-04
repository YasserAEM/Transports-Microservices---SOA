package ma.mobility.gateway;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.security.Principal;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * Point d'entrée unique : toute requête `/v1/...` qui n'est pas traitée par la gateway elle-même est envoyée au
 * microservice qui possède ce préfixe. Les chemins propres à la gateway (auth, santé, plus tard la recherche et les
 * sagas) sont plus précis et passent avant.
 */
@RestController
class ProxyController {
    private final RouteTable routes;
    private final ProxyService proxy;

    ProxyController(RouteTable routes, ProxyService proxy) {
        this.routes = routes;
        this.proxy = proxy;
    }

    @RequestMapping(value = "/v1/**",
        method = {RequestMethod.GET, RequestMethod.POST, RequestMethod.PUT, RequestMethod.DELETE})
    ResponseEntity<byte[]> forward(HttpServletRequest request, Principal principal) throws IOException {
        String path = request.getRequestURI();
        Route route = routes.resolve(path).orElseThrow(() -> new NoRouteException(path));
        String query = request.getQueryString();
        String pathAndQuery = query == null ? path : path + "?" + query;

        HttpHeaders incoming = new HttpHeaders();
        request.getHeaderNames().asIterator().forEachRemaining(name ->
            request.getHeaders(name).asIterator().forEachRemaining(value -> incoming.add(name, value)));

        return proxy.forward(route, HttpMethod.valueOf(request.getMethod()), pathAndQuery, incoming,
            request.getInputStream().readAllBytes(), principal.getName());
    }
}
