package ma.mobility.notification;

import java.text.NumberFormat;
import java.time.Clock;
import java.util.Locale;
import java.util.UUID;
import ma.mobility.events.BookingCompensated;
import ma.mobility.events.BookingConfirmed;
import ma.mobility.events.EventCodec;
import ma.mobility.events.SagaEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Traite un message : décode l'événement, crée la notification, ignore les doublons.
 *
 * <p>Le dédoublonnage repose sur la contrainte d'unicité de {@code eventId}, pas sur une lecture préalable seule :
 * deux livraisons simultanées du même événement (RabbitMQ garantit « au moins une fois ») ne produisent qu'une
 * notification.
 */
@Service
class NotificationProcessor {
    private static final Logger log = LoggerFactory.getLogger(NotificationProcessor.class);

    private final NotificationRepository notifications;
    private final Clock clock;
    private final TransactionTemplate transaction;

    NotificationProcessor(NotificationRepository notifications, Clock clock,
                          PlatformTransactionManager transactionManager) {
        this.notifications = notifications;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** @throws IllegalArgumentException si le corps n'est pas un événement valide (message à rejeter) */
    ProcessingResult process(String json) {
        SagaEvent event = EventCodec.fromJson(json);
        String message = messageFor(event);
        if (message == null) {
            log.info("NOTIFICATION ignorée (aucune notification pour {}) eventId={} sagaId={}",
                event.eventType(), event.eventId(), event.sagaId());
            return ProcessingResult.IGNORED;
        }
        if (notifications.existsByEventId(event.eventId())) {
            logDuplicate(event);
            return ProcessingResult.DUPLICATE;
        }
        Notification notification = new Notification(UUID.randomUUID().toString(), event.eventId(),
            event.eventType().name(), event.sagaId(), event.traceId(), message, event.timestamp(), clock.instant());
        try {
            transaction.executeWithoutResult(status -> notifications.saveAndFlush(notification));
        } catch (DataIntegrityViolationException race) {
            logDuplicate(event);
            return ProcessingResult.DUPLICATE;
        }
        log.info("NOTIFICATION envoyée type={} eventId={} sagaId={} message=\"{}\"",
            event.eventType(), event.eventId(), event.sagaId(), message);
        return ProcessingResult.SENT;
    }

    private static void logDuplicate(SagaEvent event) {
        log.info("NOTIFICATION doublon ignoré type={} eventId={} sagaId={}",
            event.eventType(), event.eventId(), event.sagaId());
    }

    private static String messageFor(SagaEvent event) {
        if (event instanceof BookingConfirmed confirmed) {
            NumberFormat money = NumberFormat.getNumberInstance(Locale.FRANCE);
            money.setMinimumFractionDigits(2);
            money.setMaximumFractionDigits(2);
            return "Votre réservation est confirmée (dossier " + confirmed.dossierId() + ") : total "
                + money.format(confirmed.totalMinor() / 100.0) + " MAD";
        }
        if (event instanceof BookingCompensated compensated) {
            return "Votre réservation a été annulée : " + compensated.reason();
        }
        return null;
    }
}
