package ma.mobility.events;

import java.time.Instant;
import java.util.List;

/** Contrôles communs aux constructeurs des événements. */
final class EventChecks {
    static final int MAX_TEXT_LENGTH = 200;

    private EventChecks() {
    }

    static void envelope(String eventId, String sagaId, Instant timestamp) {
        text(eventId, "eventId");
        text(sagaId, "sagaId");
        if (timestamp == null) {
            throw new IllegalArgumentException("timestamp is required");
        }
    }

    static String text(String value, String field) {
        if (value == null || value.isBlank() || value.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException(field + " must be 1 to " + MAX_TEXT_LENGTH + " characters");
        }
        return value;
    }

    static List<String> texts(List<String> values, String field) {
        if (values == null || values.isEmpty()) {
            throw new IllegalArgumentException(field + " must not be empty");
        }
        values.forEach(value -> text(value, field));
        return List.copyOf(values);
    }
}
