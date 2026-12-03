package ma.mobility.events;

import java.time.Instant;
import java.util.UUID;
import ma.mobility.canonical.TransportMode;

/** Une étape de la saga a réussi chez un fournisseur ({@code step} vaut par exemple HOLD ou CONFIRM). */
public record StepCompleted(String eventId, String sagaId, String traceId, Instant timestamp, String step,
                            TransportMode mode, String reference) implements SagaEvent {

    public StepCompleted {
        EventChecks.envelope(eventId, sagaId, timestamp);
        EventChecks.text(step, "step");
        if (mode == null) {
            throw new IllegalArgumentException("mode is required");
        }
        EventChecks.text(reference, "reference");
    }

    public static StepCompleted of(String sagaId, String traceId, String step, TransportMode mode,
                                   String reference) {
        return new StepCompleted(UUID.randomUUID().toString(), sagaId, traceId, Instant.now(), step, mode,
            reference);
    }

    @Override
    public EventType eventType() {
        return EventType.STEP_COMPLETED;
    }
}
