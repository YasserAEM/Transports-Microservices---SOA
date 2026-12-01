package ma.mobility.idempotency;

public class JournalException extends RuntimeException {
    private final int status;
    private final String code;

    JournalException(int status, String code, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
    }

    public int status() { return status; }
    public String code() { return code; }
}
