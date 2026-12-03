package ma.mobility.pricing;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Historique des devis : un devis est figé, il ne change jamais après sa création. */
@Entity
@Table(name = "quotes")
public class Quote {
    @Id
    @Column(length = 36)
    private String quoteId;

    @Column(nullable = false)
    private Instant createdAt;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "quote_lines", joinColumns = @JoinColumn(name = "quote_id"))
    private List<StoredLine> lines = new ArrayList<>();

    private long subtotalMinor;
    private long feesMinor;
    private boolean multimodal;
    private long discountMinor;
    private long totalMinor;

    protected Quote() {
    }

    Quote(String quoteId, Instant createdAt, Pricing pricing) {
        this.quoteId = quoteId;
        this.createdAt = createdAt;
        pricing.lines().forEach(line -> lines.add(new StoredLine(line)));
        this.subtotalMinor = pricing.subtotalMinor();
        this.feesMinor = pricing.feesMinor();
        this.multimodal = pricing.multimodal();
        this.discountMinor = pricing.discountMinor();
        this.totalMinor = pricing.totalMinor();
    }

    QuoteResponse toResponse() {
        return new QuoteResponse(quoteId, "MAD", lines.stream().map(StoredLine::toPricedLine).toList(),
            subtotalMinor, feesMinor, multimodal, discountMinor, totalMinor, createdAt);
    }
}
