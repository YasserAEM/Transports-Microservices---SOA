package ma.mobility.booking;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Création idempotente par sagaId :
 * <ul>
 *   <li>première requête : le dossier est créé ({@code created = true}) ;</li>
 *   <li>rejeu avec le même contenu : le dossier existant est renvoyé ({@code created = false}) ;</li>
 *   <li>même sagaId avec un autre contenu : {@link SagaConflictException}.</li>
 * </ul>
 * Le service n'est pas transactionnel : chaque appel au dépôt a sa propre transaction, ce qui permet de
 * rattraper la violation de la contrainte unique quand deux requêtes identiques arrivent en même temps.
 */
@Service
class DossierService {
    static final int MAX_LINES = 20;
    static final int MAX_ID_LENGTH = 64;
    static final long MAX_TOTAL_MINOR = 100_000_000_000L;

    record Result(DossierResponse dossier, boolean created) {}

    private final DossierRepository dossiers;
    private final Clock clock;

    DossierService(DossierRepository dossiers, Clock clock) {
        this.dossiers = dossiers;
        this.clock = clock;
    }

    Result create(DossierRequest request) {
        validate(request);
        DossierStatus status = request.status() == null ? DossierStatus.CONFIRMED : request.status();
        long total = request.totalMinor();
        List<DossierLine> lines = request.lines().stream()
            .map(line -> new DossierLine(line.mode(), line.holdId(), line.bookingRef())).toList();

        var existing = dossiers.findBySagaId(request.sagaId());
        if (existing.isPresent()) {
            return replay(existing.get(), status, total, lines);
        }
        Dossier dossier = new Dossier(UUID.randomUUID().toString(), request.sagaId(), status, clock.instant(),
            total, lines);
        try {
            return new Result(dossiers.saveAndFlush(dossier).toResponse(), true);
        } catch (DataIntegrityViolationException race) {
            // une requête identique vient de créer le dossier entre notre lecture et notre écriture
            Dossier winner = dossiers.findBySagaId(request.sagaId()).orElseThrow(() -> race);
            return replay(winner, status, total, lines);
        }
    }

    DossierResponse find(String dossierId) {
        return dossiers.findById(dossierId)
            .orElseThrow(() -> new DossierNotFoundException("Unknown dossier " + dossierId)).toResponse();
    }

    DossierResponse findBySaga(String sagaId) {
        return dossiers.findBySagaId(sagaId)
            .orElseThrow(() -> new DossierNotFoundException("No dossier for saga " + sagaId)).toResponse();
    }

    private static Result replay(Dossier existing, DossierStatus status, long total, List<DossierLine> lines) {
        DossierResponse stored = existing.toResponse();
        if (stored.status() != status || stored.totalMinor() != total || !stored.lines().equals(lines)) {
            throw new SagaConflictException(stored.sagaId());
        }
        return new Result(stored, false);
    }

    private static void validate(DossierRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("body is required");
        }
        requireId(request.sagaId(), "sagaId");
        if (request.totalMinor() == null || request.totalMinor() < 0 || request.totalMinor() > MAX_TOTAL_MINOR) {
            throw new IllegalArgumentException("totalMinor must be between 0 and " + MAX_TOTAL_MINOR);
        }
        List<DossierLineRequest> lines = request.lines();
        if (lines == null || lines.isEmpty() || lines.size() > MAX_LINES) {
            throw new IllegalArgumentException("lines must contain between 1 and " + MAX_LINES + " entries");
        }
        Set<String> holds = new HashSet<>();
        for (DossierLineRequest line : lines) {
            if (line == null || line.mode() == null) {
                throw new IllegalArgumentException("each line needs a mode");
            }
            requireId(line.holdId(), "holdId");
            if (line.bookingRef() != null) {
                requireId(line.bookingRef(), "bookingRef");
            }
            if (!holds.add(line.holdId())) {
                throw new IllegalArgumentException("Duplicate holdId " + line.holdId());
            }
        }
    }

    private static void requireId(String value, String field) {
        if (value == null || value.isBlank() || value.length() > MAX_ID_LENGTH) {
            throw new IllegalArgumentException(field + " must be 1 to " + MAX_ID_LENGTH + " characters");
        }
    }
}
