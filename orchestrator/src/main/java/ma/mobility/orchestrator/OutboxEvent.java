package ma.mobility.orchestrator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Événement à publier sur RabbitMQ, écrit dans la même transaction que le changement d'état de la saga (patron
 * « outbox »). Un relais le publie ensuite : si le broker est arrêté, l'événement attend en base au lieu d'être perdu.
 */
@Entity
@Table(name = "outbox_events")
public class OutboxEvent {
    @Id
    @Column(length = 200)
    private String eventId;

    @Column(nullable = false, length = 100)
    private String routingKey;

    @Column(nullable = false, length = 4000)
    private String payload;

    @Column(nullable = false)
    private Instant createdAt;

    private Instant publishedAt;

    protected OutboxEvent() {
    }

    OutboxEvent(String eventId, String routingKey, String payload, Instant createdAt) {
        this.eventId = eventId;
        this.routingKey = routingKey;
        this.payload = payload;
        this.createdAt = createdAt;
    }

    String eventId() {
        return eventId;
    }

    String routingKey() {
        return routingKey;
    }

    String payload() {
        return payload;
    }

    boolean isPublished() {
        return publishedAt != null;
    }

    void markPublished(Instant now) {
        this.publishedAt = now;
    }
}
