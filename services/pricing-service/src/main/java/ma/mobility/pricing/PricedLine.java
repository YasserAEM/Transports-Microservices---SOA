package ma.mobility.pricing;

import ma.mobility.canonical.TransportMode;

public record PricedLine(String offerId, TransportMode mode, long unitPriceMinor, int quantity,
                         long lineTotalMinor, long feeMinor) {}
