package ma.mobility.booking;

/** État d'un dossier de voyage. Sans statut dans la requête de création, le dossier est CONFIRMED. */
public enum DossierStatus {
    PENDING,
    CONFIRMED,
    CANCELLED
}
