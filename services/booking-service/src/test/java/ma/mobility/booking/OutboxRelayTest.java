package ma.mobility.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.time.Instant;
import ma.mobility.events.BookingConfirmed;
import ma.mobility.events.EventCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** RabbitMQ est remplacé par un double : on vérifie le relais, pas le broker. */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:booking-relay",
    "booking.outbox.poll-interval=3600000",
    "booking.outbox.initial-delay=3600000"})
class OutboxRelayTest {
    @MockitoBean
    private RabbitTemplate rabbit;

    @Autowired
    private OutboxRelay relay;

    @Autowired
    private OutboxRepository outbox;

    @BeforeEach
    void cleanUp() {
        outbox.deleteAll();
        reset(rabbit);
    }

    private OutboxEvent pending(String sagaId) {
        BookingConfirmed event = BookingConfirmed.of(sagaId, null, "d-relay", 100);
        return outbox.save(new OutboxEvent(event.eventId(), event.routingKey(), EventCodec.toJson(event),
            Instant.now()));
    }

    @Test
    void pendingEventsArePublishedOnceThenMarked() {
        OutboxEvent event = pending("saga-relay-1");

        relay.publishPending();
        relay.publishPending();

        verify(rabbit, times(1)).send(eq("mobility.events"), eq("booking.confirmed"), any(Message.class));
        assertThat(outbox.findById(event.eventId()).orElseThrow().isPublished()).isTrue();
    }

    @Test
    void anUnavailableBrokerKeepsTheEventForTheNextAttempt() {
        OutboxEvent event = pending("saga-relay-2");
        doThrow(new AmqpConnectException(new IOException("broker down")))
            .when(rabbit).send(anyString(), anyString(), any(Message.class));

        relay.publishPending();
        assertThat(outbox.findById(event.eventId()).orElseThrow().isPublished()).isFalse();

        reset(rabbit);
        relay.publishPending();
        verify(rabbit, times(1)).send(eq("mobility.events"), eq("booking.confirmed"), any(Message.class));
        assertThat(outbox.findById(event.eventId()).orElseThrow().isPublished()).isTrue();
    }

    @Test
    void nothingIsSentWhenTheOutboxIsEmpty() {
        relay.publishPending();
        verify(rabbit, never()).send(anyString(), anyString(), any(Message.class));
    }
}
