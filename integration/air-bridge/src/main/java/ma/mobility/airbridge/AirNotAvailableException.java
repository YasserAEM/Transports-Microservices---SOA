package ma.mobility.airbridge;

import ma.mobility.idempotency.BusinessRejection;

class AirNotAvailableException extends BusinessRejection {
    AirNotAvailableException(String reason) {
        super(reason == null || reason.isBlank() ? "Air resource unavailable" : reason);
    }
}
