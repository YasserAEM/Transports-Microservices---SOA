package ma.mobility.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;

/**
 * Une notification envoyée. {@code eventId} est unique : c'est la clé de dédoublonnage, la base refuse une seconde
 * notification pour le même événement même si deux consommateurs le traitent en même temps.
 */
@Entity
@Table(name = "notifications",
    uniqueConstraints = @UniqueConstraint(name = "uk_notifications_event", columnNames = "event_id"))
public class Notification {
    @Id
    @Column(length = 36)
    private String notificationId;

    @Column(name = "event_id", nullable = false, length = 200)
    private String eventId;

    @Column(nullable = false, length = 64)
    private String type;

    @Column(nullable = false, length = 200)
    private String sagaId;

    private String traceId;

    @Column(nullable = false, length = 500)
    private String message;

    @Column(nullable = false)
    private Instant eventTimestamp;

    @Column(nullable = false)
    private Instant createdAt;

    protected Notification() {
    }

    Notification(String notificationId, String eventId, String type, String sagaId, String traceId,
                 String message, Instant eventTimestamp, Instant createdAt) {
        this.notificationId = notificationId;
        this.eventId = eventId;
        this.type = type;
        this.sagaId = sagaId;
        this.traceId = traceId;
        this.message = message;
        this.eventTimestamp = eventTimestamp;
        this.createdAt = createdAt;
    }

    NotificationResponse toResponse() {
        return new NotificationResponse(notificationId, eventId, type, sagaId, traceId, message,
            eventTimestamp, createdAt);
    }
}
