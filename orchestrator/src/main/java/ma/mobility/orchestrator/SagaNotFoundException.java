package ma.mobility.orchestrator;

class SagaNotFoundException extends RuntimeException {
    SagaNotFoundException(String sagaId) {
        super("Saga inconnue : " + sagaId);
    }
}
