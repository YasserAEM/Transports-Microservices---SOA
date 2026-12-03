package ma.mobility.pricing;

class QuoteNotFoundException extends RuntimeException {
    QuoteNotFoundException(String quoteId) {
        super("Unknown quote " + quoteId);
    }
}
