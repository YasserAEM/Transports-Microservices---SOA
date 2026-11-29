package ma.mobility.canonical;

public record Offer(
    String offerId,
    TransportMode mode,
    String providerRef,
    String origin,
    String destination,
    String departure,
    String arrival,
    long priceMinor,
    String currency,
    int available
) {}
