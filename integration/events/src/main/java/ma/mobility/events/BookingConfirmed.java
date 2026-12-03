package ma.mobility.events;

import java.time.Instant;
import java.util.UUID;

/** Toutes les étapes ont réussi : le dossier de voyage est confirmé (montant en centimes MAD). */
public record BookingConfirmed(String eventId, String sagaId, String traceId, Instant timestamp, String dossierId,
                               long totalMinor) implements SagaEvent {

    public BookingConfirmed {
        EventChecks.envelope(eventId, sagaId, timestamp);
        EventChecks.text(dossierId, "dossierId");
        if (totalMinor < 0) {
            throw new IllegalArgumentException("totalMinor must not be negative");
        }
    }

    public static BookingConfirmed of(String sagaId, String traceId, String dossierId, long totalMinor) {
        return new BookingConfirmed(UUID.randomUUID().toString(), sagaId, traceId, Instant.now(), dossierId,
            totalMinor);
    }

    @Override
    public EventType eventType() {
        return EventType.BOOKING_CONFIRMED;
    }
}
