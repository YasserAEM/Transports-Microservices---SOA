package ma.mobility.orchestrator;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import ma.mobility.events.SagaEvent;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

class OutboxRelayTest {
    private final OutboxRepository repository = mock(OutboxRepository.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final OutboxRelay relay = new OutboxRelay(repository, rabbit, Clock.systemUTC());

    private OutboxEvent pending() {
        OutboxEvent event = new OutboxEvent("evt-1", "saga.step.completed", "{}", Instant.now());
        when(repository.findTop50ByPublishedAtIsNullOrderByCreatedAtAsc()).thenReturn(List.of(event));
        return event;
    }

    @Test
    void publishesPendingEventsAndMarksThemPublished() {
        OutboxEvent event = pending();

        relay.publishPending();

        verify(rabbit).send(eq(SagaEvent.EXCHANGE), eq("saga.step.completed"), any(Message.class));
        assertTrue(event.isPublished());
        verify(repository).save(event);
    }

    @Test
    void keepsTheEventWhenRabbitMqIsDown() {
        OutboxEvent event = pending();
        doThrow(new AmqpConnectException(new RuntimeException("broker arrêté")))
            .when(rabbit).send(any(String.class), any(String.class), any(Message.class));

        relay.publishPending();

        assertFalse(event.isPublished());
        verify(repository, never()).save(any(OutboxEvent.class));
    }
}
