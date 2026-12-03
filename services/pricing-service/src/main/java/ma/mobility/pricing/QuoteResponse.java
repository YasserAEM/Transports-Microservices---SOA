package ma.mobility.pricing;

import java.time.Instant;
import java.util.List;

public record QuoteResponse(String quoteId, String currency, List<PricedLine> lines, long subtotalMinor,
                            long feesMinor, boolean multimodal, long discountMinor, long totalMinor,
                            Instant createdAt) {}
