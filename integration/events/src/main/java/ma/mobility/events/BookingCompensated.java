package ma.mobility.events;

import java.time.Instant;
import java.util.UUID;

/** La saga a échoué et ses effets ont été annulés (holds libérés, réservations annulées). */
public record BookingCompensated(String eventId, String sagaId, String traceId, Instant timestamp, String reason)
    implements SagaEvent {

    public BookingCompensated {
        EventChecks.envelope(eventId, sagaId, timestamp);
        EventChecks.text(reason, "reason");
    }

    public static BookingCompensated of(String sagaId, String traceId, String reason) {
        return new BookingCompensated(UUID.randomUUID().toString(), sagaId, traceId, Instant.now(), reason);
    }

    @Override
    public EventType eventType() {
        return EventType.BOOKING_COMPENSATED;
    }
}
