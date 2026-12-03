package ma.mobility.pricing;

import ma.mobility.canonical.TransportMode;

/** Une offre à tarifer. Les types sont encadrés (Long, Integer) pour détecter un champ absent. */
public record QuoteLineRequest(String offerId, TransportMode mode, Long priceMinor, Integer quantity) {}
