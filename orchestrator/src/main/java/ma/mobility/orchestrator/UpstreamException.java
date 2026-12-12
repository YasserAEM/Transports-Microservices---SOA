package ma.mobility.orchestrator;

/**
 * Échec d'un appel à un service distant. {@code status} vaut 0 quand le service n'a pas répondu (réseau, délai).
 * {@code code} reprend le code d'erreur du contrat (NOT_AVAILABLE, PROVIDER_UNAVAILABLE, OUTCOME_UNCERTAIN...).
 */
class UpstreamException extends RuntimeException {
    private final String target;
    private final String operation;
    private final int status;
    private final String code;

    UpstreamException(String target, String operation, int status, String code, String detail) {
        super(target + " " + operation + " : " + (status == 0 ? "sans réponse" : "HTTP " + status) + " " + code
            + (detail == null || detail.isBlank() ? "" : " (" + detail + ")"));
        this.target = target;
        this.operation = operation;
        this.status = status;
        this.code = code;
    }

    String target() {
        return target;
    }

    String operation() {
        return operation;
    }

    int status() {
        return status;
    }

    String code() {
        return code;
    }
}
