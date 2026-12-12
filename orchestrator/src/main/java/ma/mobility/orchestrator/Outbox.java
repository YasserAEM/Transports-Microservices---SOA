package ma.mobility.orchestrator;

import java.time.Clock;
import ma.mobility.events.EventCodec;
import ma.mobility.events.SagaEvent;
import org.springframework.stereotype.Component;

/** Enregistre un événement dans la transaction en cours : il n'existe que si le changement d'état est enregistré. */
@Component
class Outbox {
    private final OutboxRepository events;
    private final Clock clock;

    Outbox(OutboxRepository events, Clock clock) {
        this.events = events;
        this.clock = clock;
    }

    void record(SagaEvent event) {
        events.save(new OutboxEvent(event.eventId(), event.routingKey(), EventCodec.toJson(event), clock.instant()));
    }
}
