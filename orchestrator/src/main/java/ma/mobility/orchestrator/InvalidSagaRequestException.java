package ma.mobility.orchestrator;

class InvalidSagaRequestException extends RuntimeException {
    InvalidSagaRequestException(String message) {
        super(message);
    }
}
