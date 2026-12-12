package ma.mobility.orchestrator;

import ma.mobility.canonical.TransportMode;

/** Une ligne de devis envoyée au pricing-service. */
public record QuoteLine(String offerId, TransportMode mode, long priceMinor, int quantity) {}
