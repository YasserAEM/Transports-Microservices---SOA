package ma.mobility.pricing;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import ma.mobility.canonical.TransportMode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Règles tarifaires, sans état :
 * <ul>
 *   <li>sous-total = somme de prix unitaire x quantité ;</li>
 *   <li>frais fixes : un montant par ligne selon le mode (pas par place) ;</li>
 *   <li>remise multimodale : un pourcentage du sous-total (frais exclus) dès que le devis contient au moins
 *       {@code minModes} modes différents, arrondi à la demi-unité supérieure ;</li>
 *   <li>total = sous-total + frais - remise.</li>
 * </ul>
 */
@Component
public class PricingEngine {
    static final int MAX_LINES = 20;
    static final int MAX_QUANTITY = 9;
    static final long MAX_UNIT_PRICE_MINOR = 100_000_000L;

    private final Map<TransportMode, Long> fees = new EnumMap<>(TransportMode.class);
    private final int discountPercent;
    private final int minModes;

    public PricingEngine(@Value("${pricing.fee.rail:800}") long railFee,
                         @Value("${pricing.fee.air:1500}") long airFee,
                         @Value("${pricing.fee.car:500}") long carFee,
                         @Value("${pricing.multimodal-discount-percent:5}") int discountPercent,
                         @Value("${pricing.multimodal-min-modes:2}") int minModes) {
        fees.put(TransportMode.RAIL, railFee);
        fees.put(TransportMode.AIR, airFee);
        fees.put(TransportMode.CAR, carFee);
        this.discountPercent = discountPercent;
        this.minModes = minModes;
    }

    public Pricing price(QuoteRequest request) {
        if (request == null || request.offers() == null || request.offers().isEmpty()) {
            throw new IllegalArgumentException("offers must not be empty");
        }
        List<QuoteLineRequest> offers = request.offers();
        if (offers.size() > MAX_LINES) {
            throw new IllegalArgumentException("Too many offers");
        }

        Set<String> seen = new HashSet<>();
        Set<TransportMode> modes = EnumSet.noneOf(TransportMode.class);
        long subtotal = 0;
        long totalFees = 0;
        List<PricedLine> lines = new ArrayList<>();
        for (QuoteLineRequest offer : offers) {
            validate(offer);
            if (!seen.add(offer.offerId())) {
                throw new IllegalArgumentException("Duplicate offerId " + offer.offerId());
            }
            long lineTotal = offer.priceMinor() * offer.quantity();
            long fee = fees.get(offer.mode());
            subtotal += lineTotal;
            totalFees += fee;
            modes.add(offer.mode());
            lines.add(new PricedLine(offer.offerId(), offer.mode(), offer.priceMinor(), offer.quantity(),
                lineTotal, fee));
        }

        boolean multimodal = modes.size() >= minModes;
        long discount = multimodal ? (subtotal * discountPercent + 50) / 100 : 0;
        return new Pricing(List.copyOf(lines), subtotal, totalFees, multimodal, discount,
            subtotal + totalFees - discount);
    }

    private static void validate(QuoteLineRequest offer) {
        if (offer == null || offer.offerId() == null || offer.mode() == null
            || offer.priceMinor() == null || offer.quantity() == null) {
            throw new IllegalArgumentException("offerId, mode, priceMinor and quantity are required");
        }
        String prefix = offer.mode().name() + ":";
        if (!offer.offerId().startsWith(prefix) || offer.offerId().length() == prefix.length()) {
            throw new IllegalArgumentException("offerId must start with " + prefix);
        }
        if (offer.priceMinor() < 0 || offer.priceMinor() > MAX_UNIT_PRICE_MINOR) {
            throw new IllegalArgumentException("priceMinor out of range");
        }
        if (offer.quantity() < 1 || offer.quantity() > MAX_QUANTITY) {
            throw new IllegalArgumentException("quantity must be between 1 and " + MAX_QUANTITY);
        }
    }
}
