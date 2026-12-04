package ma.mobility.notification;

import java.time.Instant;

public record NotificationResponse(String notificationId, String eventId, String type, String sagaId,
                                   String traceId, String message, Instant eventTimestamp, Instant createdAt) {}
