package ma.mobility.events;

import java.time.Instant;
import java.util.UUID;
import ma.mobility.canonical.TransportMode;

/** Une étape de la saga a échoué chez un fournisseur : la compensation va suivre. */
public record StepFailed(String eventId, String sagaId, String traceId, Instant timestamp, String step,
                         TransportMode mode, String reason) implements SagaEvent {

    public StepFailed {
        EventChecks.envelope(eventId, sagaId, timestamp);
        EventChecks.text(step, "step");
        if (mode == null) {
            throw new IllegalArgumentException("mode is required");
        }
        EventChecks.text(reason, "reason");
    }

    public static StepFailed of(String sagaId, String traceId, String step, TransportMode mode, String reason) {
        return new StepFailed(UUID.randomUUID().toString(), sagaId, traceId, Instant.now(), step, mode, reason);
    }

    @Override
    public EventType eventType() {
        return EventType.STEP_FAILED;
    }
}
