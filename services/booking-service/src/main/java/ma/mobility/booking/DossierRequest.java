package ma.mobility.booking;

import java.util.List;

/** Corps de POST /v1/dossiers. Les types encadrés (Long) permettent de détecter un champ absent. */
public record DossierRequest(String sagaId, DossierStatus status, Long totalMinor, List<DossierLineRequest> lines) {}
