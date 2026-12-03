package ma.mobility.pricing;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import ma.mobility.canonical.TransportMode;

@Embeddable
public class StoredLine {
    @Column(nullable = false)
    private String offerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TransportMode mode;

    private long unitPriceMinor;
    private int quantity;
    private long lineTotalMinor;
    private long feeMinor;

    protected StoredLine() {
    }

    StoredLine(PricedLine line) {
        this.offerId = line.offerId();
        this.mode = line.mode();
        this.unitPriceMinor = line.unitPriceMinor();
        this.quantity = line.quantity();
        this.lineTotalMinor = line.lineTotalMinor();
        this.feeMinor = line.feeMinor();
    }

    PricedLine toPricedLine() {
        return new PricedLine(offerId, mode, unitPriceMinor, quantity, lineTotalMinor, feeMinor);
    }
}
