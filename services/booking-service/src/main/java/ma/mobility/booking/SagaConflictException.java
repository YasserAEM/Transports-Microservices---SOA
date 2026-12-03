package ma.mobility.booking;

/** La saga existe déjà avec un contenu différent : ce n'est pas un rejeu, c'est une erreur de l'appelant. */
class SagaConflictException extends RuntimeException {
    SagaConflictException(String sagaId) {
        super("Saga " + sagaId + " already has a dossier with different content");
    }
}
