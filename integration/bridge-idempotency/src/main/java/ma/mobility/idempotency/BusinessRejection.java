package ma.mobility.idempotency;

/** The remote system explicitly rejected the operation without applying it. */
public class BusinessRejection extends RuntimeException {
    public BusinessRejection(String message) {
        super(message);
    }
}
