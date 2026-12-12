package ma.mobility.orchestrator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import ma.mobility.canonical.Offer;
import ma.mobility.canonical.TransportMode;
import ma.mobility.events.EventCodec;
import ma.mobility.events.SagaEvent;
import ma.mobility.events.StepCompleted;
import ma.mobility.events.StepFailed;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:orchestrator-runner",
    "orchestrator.runner.enabled=false", "orchestrator.outbox.relay-enabled=false"})
class SagaRunnerTest {
    private static final Offer RAIL = offer("RAIL:T1", TransportMode.RAIL, 5000);
    private static final Offer AIR = offer("AIR:F1", TransportMode.AIR, 120000);
    private static final Offer CAR = offer("CAR:V1", TransportMode.CAR, 30000);

    @TestConfiguration
    static class Fakes {
        @Bean
        @Primary
        FakeUpstreams fakeUpstreams() {
            return new FakeUpstreams();
        }
    }

    /** Remplace les services distants : enregistre les appels, peut refuser un hold ou tomber en panne au dossier. */
    static class FakeUpstreams implements ProviderGateway, PricingGateway, BookingGateway {
        final List<String> calls = new CopyOnWriteArrayList<>();
        volatile String failHoldFor;
        volatile boolean crashOnDossier;

        void reset() {
            calls.clear();
            failHoldFor = null;
            crashOnDossier = false;
        }

        long count(String prefix) {
            return calls.stream().filter(call -> call.startsWith(prefix)).count();
        }

        @Override
        public String hold(TransportMode mode, String offerId, int quantity, String idempotencyKey) {
            calls.add("hold " + mode + " " + offerId + " x" + quantity + " key=" + idempotencyKey);
            if (mode.name().equals(failHoldFor)) {
                throw new UpstreamException(mode.name(), "hold", 409, "NOT_AVAILABLE", null);
            }
            return "H-" + offerId;
        }

        @Override
        public String confirm(TransportMode mode, String holdId, String idempotencyKey) {
            calls.add("confirm " + mode + " " + holdId + " key=" + idempotencyKey);
            return "BR-" + holdId;
        }

        @Override
        public void cancel(TransportMode mode, String reference) {
            calls.add("cancel " + mode + " " + reference);
        }

        @Override
        public long quoteTotalMinor(List<QuoteLine> lines) {
            calls.add("quote " + lines.size());
            return lines.stream().mapToLong(line -> line.priceMinor() * line.quantity()).sum();
        }

        @Override
        public String createDossier(String sagaId, long totalMinor, List<DossierLineView> lines) {
            calls.add("dossier " + sagaId + " total=" + totalMinor + " lines=" + lines.size());
            if (crashOnDossier) {
                throw new IllegalStateException("panne simulée");
            }
            return "D-" + sagaId;
        }
    }

    @Autowired
    private SagaRunner runner;

    @Autowired
    private SagaRepository sagas;

    @Autowired
    private SagaStepRepository steps;

    @Autowired
    private OutboxRepository outbox;

    @Autowired
    private FakeUpstreams fake;

    @Autowired
    private ObjectMapper mapper;

    @BeforeEach
    void resetFake() {
        fake.reset();
    }

    private static Offer offer(String id, TransportMode mode, long priceMinor) {
        return new Offer(id, mode, id.substring(id.indexOf(':') + 1), "Casablanca", "Rabat",
            "2026-11-15T08:00:00Z", null, priceMinor, "MAD", 10);
    }

    private String newSaga(String sagaId, List<String> offerIds, List<Offer> offers, int passengers) throws Exception {
        List<Passenger> people = java.util.stream.IntStream.range(0, passengers)
            .mapToObj(i -> new Passenger("Prénom" + i, "Nom" + i)).toList();
        SagaRequest request = new SagaRequest(offerIds, people, offers);
        sagas.save(new SagaInstance(sagaId, "key-" + sagaId, "hash", mapper.writeValueAsString(request), "user",
            Instant.now()));
        return sagaId;
    }

    private List<SagaEvent> eventsOf(String sagaId) {
        return outbox.findAll().stream()
            .map(stored -> EventCodec.fromJson(stored.payload()))
            .filter(event -> event.sagaId().equals(sagaId))
            .toList();
    }

    private SagaStatusResponse status(String sagaId) {
        return sagas.findById(sagaId).orElseThrow().toResponse();
    }

    @Test
    void nominalPathHoldsConfirmsThenCreatesTheDossier() throws Exception {
        String id = newSaga("saga-nominal", List.of("RAIL:T1", "AIR:F1", "CAR:V1"), List.of(RAIL, AIR, CAR), 2);

        runner.run(id);

        assertEquals(List.of(
            "quote 3",
            "hold RAIL RAIL:T1 x2 key=saga-nominal:HOLD:RAIL:T1",
            "hold AIR AIR:F1 x2 key=saga-nominal:HOLD:AIR:F1",
            "hold CAR CAR:V1 x1 key=saga-nominal:HOLD:CAR:V1",
            "confirm RAIL H-RAIL:T1 key=saga-nominal:CONFIRM:RAIL:T1",
            "confirm AIR H-AIR:F1 key=saga-nominal:CONFIRM:AIR:F1",
            "confirm CAR H-CAR:V1 key=saga-nominal:CONFIRM:CAR:V1",
            "dossier saga-nominal total=280000 lines=3"), fake.calls);
        SagaStatusResponse result = status(id);
        assertEquals(SagaStatus.CONFIRMED, result.status());
        assertEquals("D-saga-nominal", result.dossierId());
        List<SagaStep> saved = steps.findBySagaIdOrderByStartedAtAsc(id);
        assertEquals(8, saved.size());
        assertTrue(saved.stream().allMatch(step -> step.status() == SagaStepStatus.DONE));
        List<SagaEvent> events = eventsOf(id);
        assertEquals(6, events.size());
        assertTrue(events.stream().allMatch(event -> event instanceof StepCompleted));
        assertEquals(3, events.stream().filter(e -> ((StepCompleted) e).step().equals("HOLD")).count());
        assertEquals(3, events.stream().filter(e -> ((StepCompleted) e).step().equals("CONFIRM")).count());
    }

    @Test
    void aSagaWithoutOffersFailsWithoutCallingAnyService() throws Exception {
        String id = newSaga("saga-no-offers", List.of("RAIL:T1"), null, 1);

        runner.run(id);

        assertEquals(SagaStatus.FAILED, status(id).status());
        assertTrue(status(id).failureReason().contains("offers manquantes"));
        assertTrue(fake.calls.isEmpty());
    }

    @Test
    void aRejectedHoldStopsTheSagaBeforeAnyConfirm() throws Exception {
        fake.failHoldFor = "AIR";
        String id = newSaga("saga-rejected", List.of("RAIL:T1", "AIR:F1"), List.of(RAIL, AIR), 1);

        runner.run(id);

        SagaStatusResponse result = status(id);
        assertEquals(SagaStatus.FAILED, result.status());
        assertTrue(result.failureReason().contains("NOT_AVAILABLE"));
        assertEquals(0, fake.count("confirm"));
        SagaStep failed = steps.findBySagaIdAndStepName(id, "HOLD:AIR:F1").orElseThrow();
        assertEquals(SagaStepStatus.FAILED, failed.status());
        List<SagaEvent> events = eventsOf(id);
        assertEquals(2, events.size());
        assertTrue(events.stream().anyMatch(e -> e instanceof StepCompleted c && c.mode() == TransportMode.RAIL));
        assertTrue(events.stream().anyMatch(e -> e instanceof StepFailed f && f.mode() == TransportMode.AIR
            && f.reason().contains("NOT_AVAILABLE")));
    }

    @Test
    void anInterruptedSagaResumesWithoutRepeatingFinishedSteps() throws Exception {
        fake.crashOnDossier = true;
        String id = newSaga("saga-resume", List.of("RAIL:T1", "CAR:V1"), List.of(RAIL, CAR), 1);

        runner.run(id);
        assertEquals(SagaStatus.PENDING, status(id).status());

        fake.crashOnDossier = false;
        runner.run(id);

        assertEquals(SagaStatus.CONFIRMED, status(id).status());
        assertNotNull(status(id).dossierId());
        assertEquals(2, fake.count("hold"));
        assertEquals(2, fake.count("confirm"));
        assertEquals(2, fake.count("dossier"));
        assertEquals(1, fake.count("quote"));
    }

    @Test
    void runningAFinishedSagaAgainDoesNothing() throws Exception {
        String id = newSaga("saga-twice", List.of("CAR:V1"), List.of(CAR), 1);
        runner.run(id);
        int callsAfterFirstRun = fake.calls.size();

        runner.run(id);

        assertEquals(callsAfterFirstRun, fake.calls.size());
        assertEquals(SagaStatus.CONFIRMED, status(id).status());
    }
}
