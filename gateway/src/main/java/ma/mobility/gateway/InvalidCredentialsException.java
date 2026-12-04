package ma.mobility.gateway;

class InvalidCredentialsException extends RuntimeException {
    InvalidCredentialsException() {
        super("Identifiant ou mot de passe incorrect");
    }
}
