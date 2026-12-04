package ma.mobility.booking;

import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import ma.mobility.events.BookingCompensated;
import ma.mobility.events.BookingConfirmed;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Création idempotente par sagaId :
 * <ul>
 *   <li>première requête : le dossier est créé ({@code created = true}) ;</li>
 *   <li>rejeu avec le même contenu : le dossier existant est renvoyé ({@code created = false}) ;</li>
 *   <li>même sagaId avec un autre contenu : {@link SagaConflictException}.</li>
 * </ul>
 * Le service n'est pas transactionnel : la création (dossier + événement à publier) a sa propre transaction, ce qui
 * permet de rattraper la violation de la contrainte unique quand deux requêtes identiques arrivent en même temps.
 *
 * <p>À la création d'un dossier CONFIRMED (ou CANCELLED), l'événement {@code BookingConfirmed} (ou
 * {@code BookingCompensated}) est écrit dans l'outbox dans la <b>même transaction</b> que le dossier : il existe
 * si et seulement si le dossier existe. Un rejeu ne publie rien.
 */
@Service
class DossierService {
    static final int MAX_LINES = 20;
    static final int MAX_ID_LENGTH = 64;
    static final long MAX_TOTAL_MINOR = 100_000_000_000L;

    record Result(DossierResponse dossier, boolean created) {}

    private final DossierRepository dossiers;
    private final Clock clock;
    private final Outbox outbox;
    private final TransactionTemplate transaction;

    DossierService(DossierRepository dossiers, Clock clock, Outbox outbox,
                   PlatformTransactionManager transactionManager) {
        this.dossiers = dossiers;
        this.clock = clock;
        this.outbox = outbox;
        this.transaction = new TransactionTemplate(transactionManager);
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
            DossierResponse saved = transaction.execute(tx -> {
                DossierResponse response = dossiers.saveAndFlush(dossier).toResponse();
                recordEvent(response);
                return response;
            });
            return new Result(saved, true);
        } catch (DataIntegrityViolationException race) {
            // une requête identique vient de créer le dossier entre notre lecture et notre écriture
            Dossier winner = dossiers.findBySagaId(request.sagaId()).orElseThrow(() -> race);
            return replay(winner, status, total, lines);
        }
    }

    private void recordEvent(DossierResponse dossier) {
        String traceId = currentTraceId();
        switch (dossier.status()) {
            case CONFIRMED -> outbox.record(BookingConfirmed.of(dossier.sagaId(), traceId, dossier.dossierId(),
                dossier.totalMinor()));
            case CANCELLED -> outbox.record(BookingCompensated.of(dossier.sagaId(), traceId, "Dossier annulé"));
            default -> { }
        }
    }

    /** Identifiant de la trace en cours, posé dans le contexte de log par l'agent OpenTelemetry (null sinon). */
    private static String currentTraceId() {
        String traceId = MDC.get("trace_id");
        return traceId == null || traceId.isBlank() ? null : traceId;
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
