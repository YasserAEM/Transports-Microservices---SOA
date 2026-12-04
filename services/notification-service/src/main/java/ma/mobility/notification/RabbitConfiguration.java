package ma.mobility.notification;

import java.util.Map;
import ma.mobility.events.SagaEvent;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Déclare ce dont le service a besoin au démarrage : sa file, une file des messages rejetés, et la liaison avec
 * l'exchange {@code mobility.events}. La file reçoit les événements {@code booking.*}.
 */
@Configuration
class RabbitConfiguration {
    static final String QUEUE = "notification.events";
    static final String DEAD_LETTER_QUEUE = "notification.events.dlq";
    static final String BINDING_KEY = "booking.#";

    @Bean
    TopicExchange eventsExchange() {
        return new TopicExchange(SagaEvent.EXCHANGE, true, false);
    }

    @Bean
    Queue notificationQueue() {
        return QueueBuilder.durable(QUEUE)
            .withArguments(Map.of("x-dead-letter-exchange", "", "x-dead-letter-routing-key", DEAD_LETTER_QUEUE))
            .build();
    }

    @Bean
    Queue deadLetterQueue() {
        return QueueBuilder.durable(DEAD_LETTER_QUEUE).build();
    }

    @Bean
    Binding notificationBinding(Queue notificationQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(notificationQueue).to(eventsExchange).with(BINDING_KEY);
    }
}
