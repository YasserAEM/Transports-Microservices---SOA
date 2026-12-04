package ma.mobility.notification;

import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
class EventConsumer {
    private static final Logger log = LoggerFactory.getLogger(EventConsumer.class);

    private final NotificationProcessor processor;

    EventConsumer(NotificationProcessor processor) {
        this.processor = processor;
    }

    /**
     * Un message illisible ne sera jamais plus lisible : on le rejette sans le remettre dans la file, il part dans
     * la file {@code notification.events.dlq}. Une erreur temporaire (base indisponible) est réessayée par Spring.
     */
    @RabbitListener(queues = RabbitConfiguration.QUEUE)
    void onMessage(Message message) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            processor.process(body);
        } catch (IllegalArgumentException invalid) {
            log.warn("NOTIFICATION message rejeté (événement invalide) : {}", invalid.getMessage());
            throw new AmqpRejectAndDontRequeueException("Invalid event", invalid);
        }
    }
}
