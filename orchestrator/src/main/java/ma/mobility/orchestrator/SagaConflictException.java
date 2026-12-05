package ma.mobility.orchestrator;

class SagaConflictException extends RuntimeException {
    SagaConflictException(String message) {
        super(message);
    }
}
