package ma.mobility.pricing;

import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class QuoteService {
    private final PricingEngine engine;
    private final QuoteRepository quotes;
    private final Clock clock;

    QuoteService(PricingEngine engine, QuoteRepository quotes, Clock clock) {
        this.engine = engine;
        this.quotes = quotes;
        this.clock = clock;
    }

    @Transactional
    QuoteResponse create(QuoteRequest request) {
        Pricing pricing = engine.price(request);
        Quote quote = new Quote(UUID.randomUUID().toString(), clock.instant(), pricing);
        return quotes.save(quote).toResponse();
    }

    @Transactional(readOnly = true)
    QuoteResponse find(String quoteId) {
        return quotes.findById(quoteId).orElseThrow(() -> new QuoteNotFoundException(quoteId)).toResponse();
    }
}
