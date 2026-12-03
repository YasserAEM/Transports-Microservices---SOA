package ma.mobility.booking;

class DossierNotFoundException extends RuntimeException {
    DossierNotFoundException(String message) {
        super(message);
    }
}
