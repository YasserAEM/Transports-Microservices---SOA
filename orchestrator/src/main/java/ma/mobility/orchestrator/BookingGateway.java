package ma.mobility.orchestrator;

import java.util.List;

interface BookingGateway {
    /** Crée le dossier (status CONFIRMED ou CANCELLED) et renvoie son identifiant. Idempotent par sagaId. */
    String createDossier(String sagaId, String status, long totalMinor, List<DossierLineView> lines);
}
