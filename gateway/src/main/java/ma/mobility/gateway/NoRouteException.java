package ma.mobility.gateway;

class NoRouteException extends RuntimeException {
    NoRouteException(String path) {
        super("Aucune route pour " + path);
    }
}
