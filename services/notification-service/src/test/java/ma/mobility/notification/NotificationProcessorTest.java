package ma.mobility.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import ma.mobility.events.BookingCompensated;
import ma.mobility.events.BookingConfirmed;
import ma.mobility.events.EventCodec;
import ma.mobility.events.SagaStarted;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Pas de RabbitMQ ici : le consommateur est arrêté, on appelle directement le traitement d'un message. */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:notification-processor",
    "spring.rabbitmq.listener.simple.auto-startup=false"})
class NotificationProcessorTest {
    @Autowired
    private NotificationProcessor processor;

    @Autowired
    private NotificationRepository notifications;

    @Test
    void aConfirmedBookingCreatesOneNotification() {
        String json = EventCodec.toJson(BookingConfirmed.of("saga-confirmed", "trace-1", "d-9", 113950));

        assertThat(processor.process(json)).isEqualTo(ProcessingResult.SENT);

        List<Notification> stored = notifications.findBySagaIdOrderByCreatedAtAsc("saga-confirmed");
        assertThat(stored).hasSize(1);
        NotificationResponse notification = stored.get(0).toResponse();
        assertThat(notification.type()).isEqualTo("BOOKING_CONFIRMED");
        assertThat(notification.traceId()).isEqualTo("trace-1");
        assertThat(notification.message()).contains("d-9").contains("MAD");
    }

    @Test
    void theSameEventDeliveredTwiceCreatesOneNotification() {
        String json = EventCodec.toJson(BookingConfirmed.of("saga-twice", null, "d-1", 5000));

        assertThat(processor.process(json)).isEqualTo(ProcessingResult.SENT);
        assertThat(processor.process(json)).isEqualTo(ProcessingResult.DUPLICATE);
        assertThat(processor.process(json)).isEqualTo(ProcessingResult.DUPLICATE);

        assertThat(notifications.findBySagaIdOrderByCreatedAtAsc("saga-twice")).hasSize(1);
    }

    @Test
    void twoDistinctEventsOfTheSameSagaCreateTwoNotifications() {
        assertThat(processor.process(EventCodec.toJson(BookingConfirmed.of("saga-two", null, "d-2", 100))))
            .isEqualTo(ProcessingResult.SENT);
        assertThat(processor.process(EventCodec.toJson(BookingCompensated.of("saga-two", null, "paiement refusé"))))
            .isEqualTo(ProcessingResult.SENT);

        List<Notification> stored = notifications.findBySagaIdOrderByCreatedAtAsc("saga-two");
        assertThat(stored).hasSize(2);
        List<String> messages = stored.stream().map(notification -> notification.toResponse().message()).toList();
        assertThat(messages).anyMatch(message -> message.contains("confirmée"));
        assertThat(messages).anyMatch(message -> message.contains("annulée") && message.contains("paiement refusé"));
    }

    @Test
    void eventsWithoutNotificationAreIgnored() {
        String json = EventCodec.toJson(SagaStarted.of("saga-started", null, List.of("CAR:V1")));

        assertThat(processor.process(json)).isEqualTo(ProcessingResult.IGNORED);
        assertThat(notifications.findBySagaIdOrderByCreatedAtAsc("saga-started")).isEmpty();
    }

    @Test
    void invalidMessagesAreRejected() {
        assertThatThrownBy(() -> processor.process("not json")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> processor.process("{\"type\":\"Unknown\"}"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> processor.process("{\"type\":\"BookingConfirmed\",\"sagaId\":\"s\"}"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void simultaneousDeliveriesOfOneEventCreateOneNotification() throws Exception {
        String json = EventCodec.toJson(BookingConfirmed.of("saga-race", null, "d-3", 700));
        int calls = 6;
        ExecutorService pool = Executors.newFixedThreadPool(calls);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ProcessingResult>> results = new ArrayList<>();
        for (int call = 0; call < calls; call++) {
            Callable<ProcessingResult> task = () -> {
                start.await();
                return processor.process(json);
            };
            results.add(pool.submit(task));
        }
        start.countDown();

        int sent = 0;
        for (Future<ProcessingResult> future : results) {
            if (future.get(30, TimeUnit.SECONDS) == ProcessingResult.SENT) {
                sent++;
            }
        }
        pool.shutdown();

        assertThat(sent).isEqualTo(1);
        assertThat(notifications.findBySagaIdOrderByCreatedAtAsc("saga-race")).hasSize(1);
    }
}
