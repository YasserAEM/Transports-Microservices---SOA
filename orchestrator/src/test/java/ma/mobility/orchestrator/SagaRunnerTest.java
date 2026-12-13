package ma.mobility.orchestrator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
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
    "orchestrator.runner.enabled=false", "orchestrator.outbox.relay-enabled=false",
    "orchestrator.retry.initial-delay-ms=0", "spring.profiles.active=demo"})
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

    /** Remplace les services distants : enregistre les appels et sait simuler refus, indisponibilité et pannes. */
    static class FakeUpstreams implements ProviderGateway, PricingGateway, BookingGateway {
        final List<String> calls = new CopyOnWriteArrayList<>();
        volatile String failHoldFor;
        volatile String holdFailureCode = "NOT_AVAILABLE";
        final AtomicInteger transientHoldFailures = new AtomicInteger();
        volatile String failConfirmFor;
        volatile boolean crashOnDossier;
        volatile boolean crashOnCancel;
        volatile boolean permanentCancelFailure;
        final AtomicInteger transientCancelFailures = new AtomicInteger();

        void reset() {
            calls.clear();
            failHoldFor = null;
            holdFailureCode = "NOT_AVAILABLE";
            transientHoldFailures.set(0);
            failConfirmFor = null;
            crashOnDossier = false;
            crashOnCancel = false;
            permanentCancelFailure = false;
            transientCancelFailures.set(0);
        }

        long count(String prefix) {
            return calls.stream().filter(call -> call.startsWith(prefix)).count();
        }

        @Override
        public String hold(TransportMode mode, String offerId, int quantity, String idempotencyKey) {
            calls.add("hold " + mode + " " + offerId + " x" + quantity + " key=" + idempotencyKey);
            if (transientHoldFailures.getAndDecrement() > 0) {
                throw new UpstreamException(mode.name(), "hold", 503, "JOURNAL_UNAVAILABLE", null);
            }
            if (mode.name().equals(failHoldFor)) {
                int httpStatus = switch (holdFailureCode) {
                    case "UNREACHABLE", "CIRCUIT_OPEN" -> 0;
                    case "OUTCOME_UNCERTAIN" -> 503;
                    default -> 409;
                };
                throw new UpstreamException(mode.name(), "hold", httpStatus, holdFailureCode, null);
            }
            return "H-" + offerId;
        }

        @Override
        public String confirm(TransportMode mode, String holdId, String idempotencyKey) {
            calls.add("confirm " + mode + " " + holdId + " key=" + idempotencyKey);
            if (mode.name().equals(failConfirmFor)) {
                throw new UpstreamException(mode.name(), "confirm", 409, "NOT_AVAILABLE", null);
            }
            return "BR-" + holdId;
        }

        @Override
        public void cancel(TransportMode mode, String reference) {
            calls.add("cancel " + mode + " " + reference);
            if (crashOnCancel) {
                throw new IllegalStateException("panne simulée");
            }
            if (permanentCancelFailure) {
                throw new UpstreamException(mode.name(), "cancel", 400, "INVALID_REQUEST", null);
            }
            if (transientCancelFailures.getAndDecrement() > 0) {
                throw new UpstreamException(mode.name(), "cancel", 503, "PROVIDER_UNAVAILABLE", null);
            }
        }

        @Override
        public long quoteTotalMinor(List<QuoteLine> lines) {
            calls.add("quote " + lines.size());
            return lines.stream().mapToLong(line -> line.priceMinor() * line.quantity()).sum();
        }

        @Override
        public String createDossier(String sagaId, String status, long totalMinor, List<DossierLineView> lines) {
            calls.add("dossier " + sagaId + " " + status + " total=" + totalMinor + " lines=" + lines.size());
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

    private static String holdKey(String sagaId, String offerId) {
        return "key=" + sagaId + ":HOLD:" + offerId;
    }

    private static String confirmKey(String sagaId, String offerId) {
        return "key=" + sagaId + ":CONFIRM:" + offerId;
    }

    // ---- chemin nominal

    @Test
    void nominalPathHoldsConfirmsThenCreatesTheDossier() throws Exception {
        String id = newSaga("saga-nominal", List.of("RAIL:T1", "AIR:F1", "CAR:V1"), List.of(RAIL, AIR, CAR), 2);

        runner.run(id);

        assertEquals(List.of(
            "quote 3",
            "hold RAIL RAIL:T1 x2 " + holdKey(id, "RAIL:T1"),
            "hold AIR AIR:F1 x2 " + holdKey(id, "AIR:F1"),
            "hold CAR CAR:V1 x1 " + holdKey(id, "CAR:V1"),
            "confirm RAIL H-RAIL:T1 " + confirmKey(id, "RAIL:T1"),
            "confirm AIR H-AIR:F1 " + confirmKey(id, "AIR:F1"),
            "confirm CAR H-CAR:V1 " + confirmKey(id, "CAR:V1"),
            "dossier saga-nominal CONFIRMED total=280000 lines=3"), fake.calls);
        SagaStatusResponse result = status(id);
        assertEquals(SagaStatus.CONFIRMED, result.status());
        assertEquals("D-saga-nominal", result.dossierId());
        List<SagaStep> saved = steps.findBySagaIdOrderByStartedAtAsc(id);
        assertEquals(8, saved.size());
        assertTrue(saved.stream().allMatch(step -> step.status() == SagaStepStatus.DONE));
        List<SagaEvent> events = eventsOf(id);
        assertEquals(6, events.size());
        assertTrue(events.stream().allMatch(event -> event instanceof StepCompleted));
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
    void runningAFinishedSagaAgainDoesNothing() throws Exception {
        String id = newSaga("saga-twice", List.of("CAR:V1"), List.of(CAR), 1);
        runner.run(id);
        int callsAfterFirstRun = fake.calls.size();

        runner.run(id);

        assertEquals(callsAfterFirstRun, fake.calls.size());
        assertEquals(SagaStatus.CONFIRMED, status(id).status());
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

    // ---- compensation

    @Test
    void aRejectedHoldCancelsTheEarlierHolds() throws Exception {
        fake.failHoldFor = "AIR";
        String id = newSaga("saga-rejected", List.of("RAIL:T1", "AIR:F1"), List.of(RAIL, AIR), 1);

        runner.run(id);

        assertEquals(List.of(
            "quote 2",
            "hold RAIL RAIL:T1 x1 " + holdKey(id, "RAIL:T1"),
            "hold AIR AIR:F1 x1 " + holdKey(id, "AIR:F1"),
            "cancel RAIL H-RAIL:T1",
            "dossier saga-rejected CANCELLED total=125000 lines=1"), fake.calls);
        SagaStatusResponse result = status(id);
        assertEquals(SagaStatus.COMPENSATED, result.status());
        assertTrue(result.failureReason().contains("NOT_AVAILABLE"));
        assertNull(result.dossierId());
        List<SagaEvent> events = eventsOf(id);
        assertEquals(2, events.size());
        assertTrue(events.stream().anyMatch(e -> e instanceof StepCompleted c && c.mode() == TransportMode.RAIL));
        assertTrue(events.stream().anyMatch(e -> e instanceof StepFailed f && f.mode() == TransportMode.AIR
            && f.reason().contains("NOT_AVAILABLE")));
    }

    @Test
    void aFailedConfirmCancelsEverythingInReverseOrder() throws Exception {
        fake.failConfirmFor = "AIR";
        String id = newSaga("saga-confirm-fail", List.of("RAIL:T1", "AIR:F1", "CAR:V1"), List.of(RAIL, AIR, CAR), 1);

        runner.run(id);

        assertEquals(List.of(
            "quote 3",
            "hold RAIL RAIL:T1 x1 " + holdKey(id, "RAIL:T1"),
            "hold AIR AIR:F1 x1 " + holdKey(id, "AIR:F1"),
            "hold CAR CAR:V1 x1 " + holdKey(id, "CAR:V1"),
            "confirm RAIL H-RAIL:T1 " + confirmKey(id, "RAIL:T1"),
            "confirm AIR H-AIR:F1 " + confirmKey(id, "AIR:F1"),
            "cancel CAR H-CAR:V1",
            "cancel AIR H-AIR:F1",
            "cancel RAIL BR-H-RAIL:T1",
            "dossier saga-confirm-fail CANCELLED total=155000 lines=3"), fake.calls);
        assertEquals(SagaStatus.COMPENSATED, status(id).status());
    }

    @Test
    void aTemporarilyUnavailableProviderIsRetriedDuringCompensation() throws Exception {
        fake.failConfirmFor = "CAR";
        fake.transientCancelFailures.set(2);
        String id = newSaga("saga-transient", List.of("CAR:V1"), List.of(CAR), 1);

        runner.run(id);

        assertEquals(3, fake.count("cancel"));
        assertEquals(SagaStatus.COMPENSATED, status(id).status());
    }

    @Test
    void aCompensationInterruptedByACrashResumesAndFinishes() throws Exception {
        fake.failHoldFor = "AIR";
        fake.crashOnCancel = true;
        String id = newSaga("saga-crash-cancel", List.of("RAIL:T1", "AIR:F1"), List.of(RAIL, AIR), 1);

        runner.run(id);
        assertEquals(SagaStatus.PENDING, status(id).status());

        fake.crashOnCancel = false;
        runner.run(id);

        assertEquals(SagaStatus.COMPENSATED, status(id).status());
        assertEquals(2, fake.count("hold"));
        assertEquals(2, fake.count("cancel"));
        assertEquals(1, fake.count("dossier"));
    }

    @Test
    void anUncertainHoldIsFlaggedForReconciliationAfterCancellingTheRest() throws Exception {
        fake.failHoldFor = "AIR";
        fake.holdFailureCode = "UNREACHABLE";
        String id = newSaga("saga-uncertain", List.of("RAIL:T1", "AIR:F1"), List.of(RAIL, AIR), 1);

        runner.run(id);

        SagaStatusResponse result = status(id);
        assertEquals(SagaStatus.FAILED, result.status());
        assertTrue(result.failureReason().contains("incertain"));
        assertEquals(1, fake.count("cancel RAIL"));
        assertEquals(0, fake.count("dossier"));
    }

    @Test
    void aDefinitiveCancellationErrorEndsTheSagaAsFailed() throws Exception {
        fake.failConfirmFor = "CAR";
        fake.permanentCancelFailure = true;
        String id = newSaga("saga-impossible", List.of("CAR:V1"), List.of(CAR), 1);

        runner.run(id);

        SagaStatusResponse result = status(id);
        assertEquals(SagaStatus.FAILED, result.status());
        assertTrue(result.failureReason().contains("annulation impossible"));
        assertEquals(1, fake.count("cancel"));
    }

    // ---- échec forcé de démonstration (profil demo)

    private String newDemoSaga(String sagaId, String failAt, List<String> offerIds, List<Offer> offers)
            throws Exception {
        SagaRequest request = new SagaRequest(offerIds, List.of(new Passenger("Sara", "Alami")), offers);
        sagas.save(new SagaInstance(sagaId, "key-" + sagaId, "hash", mapper.writeValueAsString(request), "user",
            failAt, Instant.now()));
        return sagaId;
    }

    @Test
    void aSimulatedConfirmFailureCancelsTheTrainAlreadyConfirmed() throws Exception {
        String id = newDemoSaga("saga-demo-confirm", "CONFIRM_AIR", List.of("RAIL:T1", "AIR:F1", "CAR:V1"),
            List.of(RAIL, AIR, CAR));

        runner.run(id);

        assertEquals(List.of(
            "quote 3",
            "hold RAIL RAIL:T1 x1 " + holdKey(id, "RAIL:T1"),
            "hold AIR AIR:F1 x1 " + holdKey(id, "AIR:F1"),
            "hold CAR CAR:V1 x1 " + holdKey(id, "CAR:V1"),
            "confirm RAIL H-RAIL:T1 " + confirmKey(id, "RAIL:T1"),
            "cancel CAR H-CAR:V1",
            "cancel AIR H-AIR:F1",
            "cancel RAIL BR-H-RAIL:T1",
            "dossier saga-demo-confirm CANCELLED total=155000 lines=3"), fake.calls);
        SagaStatusResponse result = status(id);
        assertEquals(SagaStatus.COMPENSATED, result.status());
        assertTrue(result.failureReason().contains("échec simulé"));
    }

    @Test
    void aSimulatedHoldFailureCancelsTheEarlierHold() throws Exception {
        String id = newDemoSaga("saga-demo-hold", "HOLD_AIR", List.of("RAIL:T1", "AIR:F1"), List.of(RAIL, AIR));

        runner.run(id);

        assertEquals(1, fake.count("hold RAIL"));
        assertEquals(0, fake.count("hold AIR"));
        assertEquals(1, fake.count("cancel RAIL H-RAIL:T1"));
        assertEquals(SagaStatus.COMPENSATED, status(id).status());
    }

    // ---- reprises de la phase aller

    @Test
    void aTemporarilyUnavailableJournalIsRetriedWithTheSameKey() throws Exception {
        fake.transientHoldFailures.set(2);
        String id = newSaga("saga-retry-hold", List.of("CAR:V1"), List.of(CAR), 1);

        runner.run(id);

        assertEquals(SagaStatus.CONFIRMED, status(id).status());
        assertEquals(3, fake.count("hold CAR CAR:V1 x1 " + holdKey(id, "CAR:V1")));
        assertEquals(0, fake.count("cancel"));
        List<SagaEvent> events = eventsOf(id);
        assertTrue(events.stream().noneMatch(event -> event instanceof StepFailed));
    }

    @Test
    void anUnreachableProviderStopsAfterTheAllowedAttempts() throws Exception {
        fake.failHoldFor = "AIR";
        fake.holdFailureCode = "UNREACHABLE";
        String id = newSaga("saga-unreachable", List.of("RAIL:T1", "AIR:F1"), List.of(RAIL, AIR), 1);

        runner.run(id);

        assertEquals(3, fake.count("hold AIR"));
        List<SagaEvent> failures = eventsOf(id).stream().filter(event -> event instanceof StepFailed).toList();
        assertEquals(1, failures.size());
    }

    @Test
    void anUncertainOutcomeIsNeverRetried() throws Exception {
        fake.failHoldFor = "AIR";
        fake.holdFailureCode = "OUTCOME_UNCERTAIN";
        String id = newSaga("saga-outcome-uncertain", List.of("RAIL:T1", "AIR:F1"), List.of(RAIL, AIR), 1);

        runner.run(id);

        assertEquals(1, fake.count("hold AIR"));
        SagaStatusResponse result = status(id);
        assertEquals(SagaStatus.FAILED, result.status());
        assertTrue(result.failureReason().contains("incertain"));
    }

    @Test
    void retryClassificationFollowsTheProviderContract() {
        assertTrue(SagaRunner.isRetryable(new UpstreamException("AIR", "hold", 0, "UNREACHABLE", null)));
        assertTrue(SagaRunner.isRetryable(new UpstreamException("AIR", "hold", 409, "REQUEST_IN_PROGRESS", null)));
        assertTrue(SagaRunner.isRetryable(new UpstreamException("AIR", "confirm", 503, "JOURNAL_UNAVAILABLE", null)));
        assertTrue(SagaRunner.isRetryable(new UpstreamException("AIR", "cancel", 503, "PROVIDER_UNAVAILABLE", null)));
        assertTrue(SagaRunner.isRetryable(new UpstreamException("PRICING", "quote", 502, "HTTP_502", null)));
        assertTrue(SagaRunner.isRetryable(new UpstreamException("RAIL", "hold", 0, "CIRCUIT_OPEN", null)));
        org.junit.jupiter.api.Assertions.assertFalse(SagaRunner.isRetryable(
            new UpstreamException("AIR", "hold", 503, "OUTCOME_UNCERTAIN", null)));
        org.junit.jupiter.api.Assertions.assertFalse(SagaRunner.isRetryable(
            new UpstreamException("AIR", "hold", 409, "NOT_AVAILABLE", null)));
        org.junit.jupiter.api.Assertions.assertFalse(SagaRunner.isRetryable(
            new UpstreamException("AIR", "hold", 409, "IDEMPOTENCY_CONFLICT", null)));
        org.junit.jupiter.api.Assertions.assertFalse(SagaRunner.isRetryable(
            new UpstreamException("AIR", "hold", 503, "PROVIDER_UNAVAILABLE", null)));
        org.junit.jupiter.api.Assertions.assertFalse(SagaRunner.isRetryable(
            new UpstreamException("PRICING", "quote", 400, "INVALID_REQUEST", null)));
    }

    @Test
    void anOpenCircuitIsNotAnUncertainOutcome() throws Exception {
        fake.failHoldFor = "AIR";
        fake.holdFailureCode = "CIRCUIT_OPEN";
        String id = newSaga("saga-circuit-open", List.of("RAIL:T1", "AIR:F1"), List.of(RAIL, AIR), 1);

        runner.run(id);

        assertEquals(SagaStatus.COMPENSATED, status(id).status());
        assertEquals(1, fake.count("cancel RAIL"));
    }
}
