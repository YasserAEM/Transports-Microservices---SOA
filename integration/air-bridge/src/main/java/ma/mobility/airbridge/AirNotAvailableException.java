package ma.mobility.airbridge;

class AirNotAvailableException extends RuntimeException {
    AirNotAvailableException(String reason) {
        super(reason == null || reason.isBlank() ? "Air resource unavailable" : reason);
    }
}
