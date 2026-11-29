package ma.mobility.canonical;

public record HoldRequest(
    String offerId,
    int quantity
) {}
