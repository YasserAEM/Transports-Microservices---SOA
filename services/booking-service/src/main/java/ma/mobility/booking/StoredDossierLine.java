package ma.mobility.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import ma.mobility.canonical.TransportMode;

@Embeddable
public class StoredDossierLine {
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TransportMode mode;

    @Column(nullable = false, length = 64)
    private String holdId;

    @Column(length = 64)
    private String bookingRef;

    protected StoredDossierLine() {
    }

    StoredDossierLine(DossierLine line) {
        this.mode = line.mode();
        this.holdId = line.holdId();
        this.bookingRef = line.bookingRef();
    }

    DossierLine toLine() {
        return new DossierLine(mode, holdId, bookingRef);
    }
}
