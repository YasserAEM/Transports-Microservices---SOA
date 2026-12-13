package ma.mobility.orchestrator;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import ma.mobility.events.SagaEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Publie sur RabbitMQ les événements en attente dans l'outbox, dans l'ordre de création. Garantie « au moins une
 * fois » : si le service s'arrête entre l'envoi et le marquage, l'événement repart au redémarrage ; les consommateurs
 * dédoublonnent par {@code eventId}.
 */
@Component
@ConditionalOnProperty(name = "orchestrator.outbox.relay-enabled", havingValue = "true", matchIfMissing = true)
class OutboxRelay {
    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository events;
    private final RabbitTemplate rabbit;
    private final Clock clock;

    OutboxRelay(OutboxRepository events, RabbitTemplate rabbit, Clock clock) {
        this.events = events;
        this.rabbit = rabbit;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${orchestrator.outbox.poll-interval:1000}",
        initialDelayString = "${orchestrator.outbox.initial-delay:2000}")
    void publishPending() {
        for (OutboxEvent event : events.findTop50ByPublishedAtIsNullOrderByCreatedAtAsc()) {
            try {
                Message message = MessageBuilder.withBody(event.payload().getBytes(StandardCharsets.UTF_8))
                    .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                    .setMessageId(event.eventId())
                    .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                    .build();
                rabbit.send(SagaEvent.EXCHANGE, event.routingKey(), message);
            } catch (AmqpException unavailable) {
                log.warn("OUTBOX RabbitMQ indisponible, l'événement {} sera renvoyé : {}", event.eventId(),
                    unavailable.getMessage());
                return;
            }
            event.markPublished(clock.instant());
            events.save(event);
            log.info("OUTBOX événement publié routingKey={} eventId={}", event.routingKey(), event.eventId());
        }
    }
}
