package ma.mobility.booking;

import java.time.Instant;
import java.util.List;

public record DossierResponse(String dossierId, String sagaId, DossierStatus status, String currency,
                              List<DossierLine> lines, long totalMinor, Instant createdAt) {}
