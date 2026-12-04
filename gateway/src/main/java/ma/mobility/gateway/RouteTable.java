package ma.mobility.gateway;

import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Table de routage : quel préfixe `/v1/...` part vers quel microservice. */
@Component
class RouteTable {
    private final List<Route> routes;

    RouteTable(GatewayProperties properties) {
        GatewayProperties.Upstreams up = properties.getUpstreams();
        this.routes = List.of(
            new Route("/v1/quotes", "pricing", trim(up.getPricing())),
            new Route("/v1/dossiers", "booking", trim(up.getBooking())),
            new Route("/v1/notifications", "notification", trim(up.getNotification())),
            new Route("/v1/offers", "carsharing", trim(up.getCarsharing())),
            new Route("/v1/holds", "carsharing", trim(up.getCarsharing())));
    }

    Optional<Route> resolve(String path) {
        return routes.stream().filter(route -> route.matches(path)).findFirst();
    }

    private static String trim(String baseUrl) {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }
}
