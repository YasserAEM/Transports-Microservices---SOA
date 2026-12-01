package ma.mobility.railbridge;

import ma.mobility.idempotency.BusinessRejection;

class RailNotAvailableException extends BusinessRejection {
    RailNotAvailableException(String reason) {
        super(reason == null || reason.isBlank() ? "Rail resource unavailable" : reason);
    }
}
