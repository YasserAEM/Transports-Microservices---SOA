package ma.mobility.idempotency;

import static org.assertj.core.api.Assertions.*;

import java.nio.file.Path;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

class RequestJournalTest {
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @Import(JournalConfiguration.class)
    static class Application {}

    private ConfigurableApplicationContext open(Path directory) {
        return new SpringApplicationBuilder(Application.class).web(WebApplicationType.NONE)
            .run("--spring.datasource.url=jdbc:h2:file:" + directory.resolve("requests") + ";WRITE_DELAY=0",
                 "--spring.jpa.hibernate.ddl-auto=update");
    }

    private static final Supplier<String> NO_CALL = () -> {
        throw new AssertionError("Unexpected remote call");
    };

    @Test
    void retainsAllOutcomesAndFencesInterruptedCallsAcrossRestart(@TempDir Path directory) {
        AtomicInteger calls = new AtomicInteger();
        try (var context = open(directory)) {
            var journal = context.getBean(RequestJournal.class);
            Supplier<String> hold = () -> "hold-" + calls.incrementAndGet();
            assertThat(journal.hold("one", "offer", 1, hold)).isEqualTo("hold-1");
            assertThat(journal.hold("one", "offer", 1, NO_CALL)).isEqualTo("hold-1");
            assertThat(journal.hold("two", "offer", 1, hold)).isEqualTo("hold-2");
            expectCode(() -> journal.hold("one", "offer", 2, NO_CALL), "IDEMPOTENCY_CONFLICT");
            assertThat(journal.confirm("hold-1", null, () -> "booking")).isEqualTo("booking");
            assertThatThrownBy(() -> journal.hold("refused", "offer", 3, () -> {
                throw new BusinessRejection("No seats");
            })).isInstanceOf(BusinessRejection.class);
            expectCode(() -> journal.confirm("timeout", null, () -> {
                throw new IllegalStateException("Lost reply");
            }), "OUTCOME_UNCERTAIN");
            context.getBean(RequestRepository.class).saveAndFlush(
                new ProcessedRequest("HOLD", "interrupted", "1:offer", null));
        }
        try (var context = open(directory)) {
            var journal = context.getBean(RequestJournal.class);
            assertThat(journal.hold("one", "offer", 1, NO_CALL)).isEqualTo("hold-1");
            assertThat(journal.confirm("hold-1", "another-key", NO_CALL)).isEqualTo("booking");
            assertThatThrownBy(() -> journal.hold("refused", "offer", 3, NO_CALL))
                .isInstanceOf(BusinessRejection.class).hasMessage("No seats");
            expectCode(() -> journal.confirm("timeout", null, NO_CALL), "OUTCOME_UNCERTAIN");
            expectCode(() -> journal.hold("interrupted", "offer", 1, NO_CALL), "OUTCOME_UNCERTAIN");
        }
    }

    @Test
    void concurrentCallsObserveCommittedClaim(@TempDir Path directory) throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var context = open(directory)) {
            var journal = context.getBean(RequestJournal.class);
            var first = executor.submit(() -> journal.hold("key", "offer", 1, () -> {
                entered.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("Timeout");
                } catch (InterruptedException error) {
                    throw new AssertionError(error);
                }
                return "hold";
            }));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
                expectCode(() -> journal.hold("key", "offer", 1, NO_CALL), "REQUEST_IN_PROGRESS");
                expectCode(() -> journal.hold("key", "other", 1, NO_CALL), "IDEMPOTENCY_CONFLICT");
            } finally {
                release.countDown();
            }
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("hold");
        } finally {
            executor.shutdownNow();
        }
    }

    private static void expectCode(Runnable action, String code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(JournalException.class,
            error -> assertThat(error.code()).isEqualTo(code));
    }
}
