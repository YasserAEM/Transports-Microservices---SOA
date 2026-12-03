package ma.mobility.events;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Une saga de réservation démarre pour les offres retenues. */
public record SagaStarted(String eventId, String sagaId, String traceId, Instant timestamp, List<String> offerIds)
    implements SagaEvent {

    public SagaStarted {
        EventChecks.envelope(eventId, sagaId, timestamp);
        offerIds = EventChecks.texts(offerIds, "offerIds");
    }

    public static SagaStarted of(String sagaId, String traceId, List<String> offerIds) {
        return new SagaStarted(UUID.randomUUID().toString(), sagaId, traceId, Instant.now(), offerIds);
    }

    @Override
    public EventType eventType() {
        return EventType.SAGA_STARTED;
    }
}
