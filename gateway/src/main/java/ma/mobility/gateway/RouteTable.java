package ma.mobility.gateway;

import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Table de routage : quel préfixe `/v1/...` part vers quel microservice. */
@Component
class RouteTable {
    private final List<Route> routes;
    private final Route sagas;

    RouteTable(GatewayProperties properties) {
        GatewayProperties.Upstreams up = properties.getUpstreams();
        this.sagas = new Route("/v1/sagas", "orchestrator", trim(up.getOrchestrator()));
        this.routes = List.of(
            sagas,
            new Route("/v1/quotes", "pricing", trim(up.getPricing())),
            new Route("/v1/dossiers", "booking", trim(up.getBooking())),
            new Route("/v1/notifications", "notification", trim(up.getNotification())),
            new Route("/v1/offers", "carsharing", trim(up.getCarsharing())),
            new Route("/v1/holds", "carsharing", trim(up.getCarsharing())));
    }

    /** La route de l'orchestrateur : `POST /v1/bookings` est relayé vers son `POST /v1/sagas`. */
    Route sagas() {
        return sagas;
    }

    Optional<Route> resolve(String path) {
        return routes.stream().filter(route -> route.matches(path)).findFirst();
    }

    private static String trim(String baseUrl) {
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }
}
