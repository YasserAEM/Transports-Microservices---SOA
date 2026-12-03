package ma.mobility.booking;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Dossier de voyage : une ligne par mode réservé. La colonne saga_id est unique, c'est elle qui rend la
 * création idempotente : rejouer la même saga ne peut jamais produire un second dossier.
 */
@Entity
@Table(name = "dossiers",
    uniqueConstraints = @UniqueConstraint(name = "uk_dossiers_saga_id", columnNames = "saga_id"))
public class Dossier {
    @Id
    @Column(length = 36)
    private String dossierId;

    @Column(name = "saga_id", nullable = false, length = 64)
    private String sagaId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private DossierStatus status;

    @Column(nullable = false)
    private Instant createdAt;

    private long totalMinor;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "dossier_lines", joinColumns = @JoinColumn(name = "dossier_id"))
    @OrderColumn(name = "line_index")
    private List<StoredDossierLine> lines = new ArrayList<>();

    protected Dossier() {
    }

    Dossier(String dossierId, String sagaId, DossierStatus status, Instant createdAt, long totalMinor,
            List<DossierLine> lines) {
        this.dossierId = dossierId;
        this.sagaId = sagaId;
        this.status = status;
        this.createdAt = createdAt;
        this.totalMinor = totalMinor;
        lines.forEach(line -> this.lines.add(new StoredDossierLine(line)));
    }

    DossierResponse toResponse() {
        return new DossierResponse(dossierId, sagaId, status, "MAD",
            lines.stream().map(StoredDossierLine::toLine).toList(), totalMinor, createdAt);
    }
}
