package ma.mobility.orchestrator;

import java.util.List;

interface BookingGateway {
    /** Crée le dossier CONFIRMED et renvoie son identifiant. Idempotent par sagaId côté booking-service. */
    String createDossier(String sagaId, long totalMinor, List<DossierLineView> lines);
}
