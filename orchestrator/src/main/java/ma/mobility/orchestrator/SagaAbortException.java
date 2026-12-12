package ma.mobility.orchestrator;

/** La saga ne peut pas démarrer ou continuer pour une raison propre à la demande (offres manquantes, doublons...). */
class SagaAbortException extends RuntimeException {
    SagaAbortException(String message) {
        super(message);
    }
}
