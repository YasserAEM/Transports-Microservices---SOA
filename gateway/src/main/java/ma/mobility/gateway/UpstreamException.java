package ma.mobility.gateway;

import org.springframework.http.HttpStatus;

/** Le service visé ne répond pas (502) ou trop lentement (504) : la gateway le dit au lieu de rester bloquée. */
class UpstreamException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    UpstreamException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    HttpStatus status() {
        return status;
    }

    String code() {
        return code;
    }
}
