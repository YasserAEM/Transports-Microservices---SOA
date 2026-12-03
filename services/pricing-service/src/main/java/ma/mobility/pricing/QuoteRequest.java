package ma.mobility.pricing;

import java.util.List;

public record QuoteRequest(List<QuoteLineRequest> offers) {}
