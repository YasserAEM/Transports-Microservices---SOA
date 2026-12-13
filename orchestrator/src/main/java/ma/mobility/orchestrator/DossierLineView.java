package ma.mobility.orchestrator;

import ma.mobility.canonical.TransportMode;

/** Une ligne du dossier de voyage envoyée au booking-service. */
public record DossierLineView(TransportMode mode, String holdId, String bookingRef) {}
