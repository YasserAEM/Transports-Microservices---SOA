package ma.mobility.railbridge;

class RailNotAvailableException extends RuntimeException {
    RailNotAvailableException(String reason) {
        super(reason == null || reason.isBlank() ? "Rail resource unavailable" : reason);
    }
}
