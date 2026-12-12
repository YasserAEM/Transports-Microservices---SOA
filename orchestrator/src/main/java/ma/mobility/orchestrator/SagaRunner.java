package ma.mobility.orchestrator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.function.Supplier;
import ma.mobility.canonical.Offer;
import ma.mobility.canonical.TransportMode;
import ma.mobility.events.SagaEvent;
import ma.mobility.events.StepCompleted;
import ma.mobility.events.StepFailed;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Exécute une saga : devis, holds, confirms, puis création du dossier. Chaque étape est écrite en base avant l'appel
 * distant et après la réponse, avec une clé d'idempotence stable ({@code sagaId:ÉTAPE:offerId}) : rejouer une saga
 * interrompue ne produit jamais un second hold ni un second dossier.
 *
 * Si une étape échoue, la saga passe en mode « compensation » (persisté) : tout ce qui a été réservé ou confirmé est
 * annulé en ordre inverse, chaque annulation étant rejouée tant que le fournisseur est momentanément indisponible.
 * La saga finit COMPENSATED (tout est annulé), ou FAILED (rien n'avait été réservé, ou une intervention est requise).
 */
@Component
class SagaRunner {
    private static final Logger log = LoggerFactory.getLogger(SagaRunner.class);
    private static final Set<String> TRANSIENT_CODES =
        Set.of("PROVIDER_UNAVAILABLE", "JOURNAL_UNAVAILABLE", "REQUEST_IN_PROGRESS", "UNREACHABLE");

    private final SagaRepository sagas;
    private final SagaStepRepository steps;
    private final SagaJournal journal;
    private final DemoMode demo;
    private final ProviderGateway providers;
    private final PricingGateway pricing;
    private final BookingGateway booking;
    private final ObjectMapper mapper;
    private final ExecutorService executor;
    private final Clock clock;
    private final boolean enabled;
    private final int maxAttempts;
    private final long retryDelayMs;
    private final Set<String> running = ConcurrentHashMap.newKeySet();

    SagaRunner(SagaRepository sagas, SagaStepRepository steps, SagaJournal journal, DemoMode demo,
               ProviderGateway providers,
               PricingGateway pricing, BookingGateway booking, ObjectMapper mapper, ExecutorService sagaExecutor,
               Clock clock,
               @Value("${orchestrator.runner.enabled:true}") boolean enabled,
               @Value("${orchestrator.compensation.max-attempts:5}") int maxAttempts,
               @Value("${orchestrator.compensation.retry-delay-ms:1000}") long retryDelayMs) {
        this.sagas = sagas;
        this.steps = steps;
        this.journal = journal;
        this.demo = demo;
        this.providers = providers;
        this.pricing = pricing;
        this.booking = booking;
        this.mapper = mapper;
        this.executor = sagaExecutor;
        this.clock = clock;
        this.enabled = enabled;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.retryDelayMs = Math.max(0, retryDelayMs);
    }

    /** Lance la saga en arrière-plan (sans effet quand le runner est désactivé, par exemple dans les tests HTTP). */
    void submit(String sagaId) {
        if (enabled) {
            executor.submit(() -> run(sagaId));
        }
    }

    /** Au démarrage, reprend toute saga restée PENDING (arrêt brutal, redémarrage). */
    @EventListener(ApplicationReadyEvent.class)
    void resumePending() {
        if (!enabled) {
            return;
        }
        for (SagaInstance saga : sagas.findByStatus(SagaStatus.PENDING)) {
            log.info("Reprise de la saga {}", saga.sagaId());
            submit(saga.sagaId());
        }
    }

    /** Une compensation qui n'a pas pu aboutir (fournisseur indisponible) est reprise périodiquement. */
    @Scheduled(fixedDelayString = "${orchestrator.compensation.resume-interval-ms:30000}",
        initialDelayString = "${orchestrator.compensation.resume-interval-ms:30000}")
    void resumeCompensations() {
        if (!enabled) {
            return;
        }
        for (SagaInstance saga : sagas.findByStatus(SagaStatus.PENDING)) {
            if (saga.isCompensating()) {
                submit(saga.sagaId());
            }
        }
    }

    /** Exécution synchrone d'une saga. Une même saga ne tourne jamais deux fois en parallèle. */
    void run(String sagaId) {
        if (!running.add(sagaId)) {
            return;
        }
        try {
            execute(sagaId);
        } catch (RuntimeException e) {
            // Erreur inattendue (par exemple base indisponible) : la saga reste PENDING et sera reprise.
            log.error("Saga {} interrompue, elle sera reprise : {}", sagaId, e.toString());
        } finally {
            running.remove(sagaId);
        }
    }

    private void execute(String sagaId) {
        SagaInstance saga = sagas.findById(sagaId).orElse(null);
        if (saga == null || saga.status() != SagaStatus.PENDING) {
            return;
        }
        if (saga.isCompensating()) {
            compensate(saga);
            return;
        }
        try {
            SagaRequest request = mapper.readValue(saga.requestJson(), SagaRequest.class);
            List<Offer> offers = selectOffers(request);
            int passengers = request.passengers().size();
            String failAt = demo.enabled() ? saga.demoFailAt() : null;

            List<QuoteLine> quoteLines = new ArrayList<>();
            for (Offer offer : offers) {
                quoteLines.add(new QuoteLine(offer.offerId(), offer.mode(), offer.priceMinor(),
                    quantity(offer.mode(), passengers)));
            }
            long total = Long.parseLong(step(sagaId, "QUOTE", null, null,
                () -> String.valueOf(pricing.quoteTotalMinor(quoteLines))));

            Map<String, String> holds = new LinkedHashMap<>();
            for (Offer offer : offers) {
                holds.put(offer.offerId(), step(sagaId, "HOLD:" + offer.offerId(), offer.mode(), "HOLD",
                    () -> {
                        simulateFailure(failAt, "HOLD", offer.mode());
                        return providers.hold(offer.mode(), offer.offerId(), quantity(offer.mode(), passengers),
                            sagaId + ":HOLD:" + offer.offerId());
                    }));
            }

            Map<String, String> bookings = new LinkedHashMap<>();
            for (Offer offer : offers) {
                bookings.put(offer.offerId(), step(sagaId, "CONFIRM:" + offer.offerId(), offer.mode(), "CONFIRM",
                    () -> {
                        simulateFailure(failAt, "CONFIRM", offer.mode());
                        return providers.confirm(offer.mode(), holds.get(offer.offerId()),
                            sagaId + ":CONFIRM:" + offer.offerId());
                    }));
            }

            List<DossierLineView> lines = new ArrayList<>();
            for (Offer offer : offers) {
                lines.add(new DossierLineView(offer.mode(), holds.get(offer.offerId()), bookings.get(offer.offerId())));
            }
            String dossierId = step(sagaId, "DOSSIER", null, null,
                () -> booking.createDossier(sagaId, "CONFIRMED", total, lines));

            saga.markConfirmed(dossierId, clock.instant());
            sagas.save(saga);
            log.info("Saga {} confirmée, dossier {}", sagaId, dossierId);
        } catch (SagaAbortException | UpstreamException e) {
            saga.beginCompensation(e.getMessage(), clock.instant());
            sagas.save(saga);
            log.warn("Saga {} en échec, compensation : {}", sagaId, e.getMessage());
            compensate(saga);
        } catch (JsonProcessingException e) {
            fail(saga, "demande illisible");
        }
    }

    /** Échec de démonstration (profil demo) : refus définitif simulé, sans appeler le fournisseur. */
    private static void simulateFailure(String failAt, String phase, TransportMode mode) {
        if (failAt != null && failAt.equals(phase + "_" + mode.name())) {
            throw new UpstreamException(mode.name(), phase.toLowerCase(), 409, "NOT_AVAILABLE",
                "échec simulé par " + DemoMode.HEADER + "=" + failAt);
        }
    }

    // ---- compensation

    /** Annule, en ordre inverse, ce qui a été réservé. Chaque annulation est une étape persistée, donc reprenable. */
    private void compensate(SagaInstance saga) {
        String sagaId = saga.sagaId();
        List<String> offerIds;
        try {
            offerIds = new ArrayList<>(mapper.readValue(saga.requestJson(), SagaRequest.class).offerIds());
        } catch (JsonProcessingException e) {
            fail(saga, saga.failureReason());
            return;
        }
        Collections.reverse(offerIds);
        List<DossierLineView> cancelled = new ArrayList<>();
        List<String> uncertain = new ArrayList<>();
        try {
            for (String offerId : offerIds) {
                SagaStep hold = steps.findBySagaIdAndStepName(sagaId, "HOLD:" + offerId).orElse(null);
                SagaStep confirm = steps.findBySagaIdAndStepName(sagaId, "CONFIRM:" + offerId).orElse(null);
                if (hold != null && hold.status() == SagaStepStatus.FAILED && !"NOT_AVAILABLE".equals(hold.errorCode())) {
                    uncertain.add(offerId);
                }
                String holdId = isDone(hold) ? hold.reference() : null;
                String bookingRef = isDone(confirm) ? confirm.reference() : null;
                String reference = bookingRef != null ? bookingRef : holdId;
                if (reference == null) {
                    continue;
                }
                TransportMode mode = hold.mode();
                stepWithRetry(sagaId, "CANCEL:" + offerId, mode, () -> {
                    providers.cancel(mode, reference);
                    return reference;
                });
                if (holdId != null) {
                    cancelled.add(new DossierLineView(mode, holdId, bookingRef));
                }
            }

            if (!uncertain.isEmpty()) {
                fail(saga, saga.failureReason() + " ; résultat incertain du hold pour " + uncertain
                    + " : à réconcilier avec l'opérateur");
                return;
            }
            if (cancelled.isEmpty()) {
                fail(saga, saga.failureReason());
                return;
            }
            long total = steps.findBySagaIdAndStepName(sagaId, "QUOTE")
                .filter(step -> step.status() == SagaStepStatus.DONE)
                .map(step -> Long.parseLong(step.reference()))
                .orElse(0L);
            String dossierId = null;
            try {
                dossierId = stepWithRetry(sagaId, "DOSSIER_CANCELLED", null,
                    () -> booking.createDossier(sagaId, "CANCELLED", total, cancelled));
            } catch (CompensationImpossible e) {
                log.warn("Saga {} : tout est annulé mais le dossier annulé n'a pas pu être créé : {}", sagaId,
                    e.getMessage());
            }
            saga.markCompensated(clock.instant());
            sagas.save(saga);
            log.info("Saga {} compensée, dossier annulé {}", sagaId, dossierId);
        } catch (CompensationDeferred e) {
            log.warn("Saga {} : compensation à reprendre plus tard : {}", sagaId, e.getMessage());
        } catch (CompensationImpossible e) {
            fail(saga, saga.failureReason() + " ; annulation impossible : " + e.getMessage());
        }
    }

    private static boolean isDone(SagaStep step) {
        return step != null && step.status() == SagaStepStatus.DONE;
    }

    /** Un fournisseur momentanément indisponible ou injoignable se réessaie ; toute autre erreur est définitive. */
    private static boolean isTransient(UpstreamException e) {
        return e.status() == 0 || e.status() == 503 || TRANSIENT_CODES.contains(e.code());
    }

    /** Étape de compensation : réessayée sur erreur transitoire, abandonnée (puis reprise plus tard) au-delà. */
    private String stepWithRetry(String sagaId, String name, TransportMode mode, Supplier<String> action) {
        for (int attempt = 1; ; attempt++) {
            try {
                return step(sagaId, name, mode, null, action);
            } catch (UpstreamException e) {
                if (!isTransient(e)) {
                    throw new CompensationImpossible(e.getMessage());
                }
                if (attempt >= maxAttempts) {
                    throw new CompensationDeferred(e.getMessage());
                }
                pause();
            }
        }
    }

    private void pause() {
        if (retryDelayMs == 0) {
            return;
        }
        try {
            Thread.sleep(retryDelayMs);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CompensationDeferred("interrompu");
        }
    }

    /** La compensation ne peut pas aboutir pour l'instant : la saga reste PENDING et sera reprise. */
    private static class CompensationDeferred extends RuntimeException {
        CompensationDeferred(String message) {
            super(message);
        }
    }

    /** La compensation est impossible sans intervention (erreur définitive de l'opérateur). */
    private static class CompensationImpossible extends RuntimeException {
        CompensationImpossible(String message) {
            super(message);
        }
    }

    private void fail(SagaInstance saga, String reason) {
        saga.markFailed(reason, clock.instant());
        sagas.save(saga);
        log.warn("Saga {} en échec : {}", saga.sagaId(), reason);
    }

    private static List<Offer> selectOffers(SagaRequest request) {
        if (request.offers() == null || request.offers().isEmpty()) {
            throw new SagaAbortException("offers manquantes : la gateway doit joindre les offres de la recherche");
        }
        if (new HashSet<>(request.offerIds()).size() != request.offerIds().size()) {
            throw new SagaAbortException("offerIds en double");
        }
        List<Offer> selected = new ArrayList<>();
        for (String offerId : request.offerIds()) {
            Offer offer = request.offers().stream()
                .filter(candidate -> offerId.equals(candidate.offerId()))
                .findFirst()
                .orElseThrow(() -> new SagaAbortException("offre absente de offers : " + offerId));
            if (offer.mode() == null || offer.priceMinor() < 0) {
                throw new SagaAbortException("offre incomplète (mode ou prix) : " + offerId);
            }
            selected.add(offer);
        }
        return selected;
    }

    /** Un véhicule d'autopartage se réserve à l'unité, un siège (train, avion) par passager. */
    private static int quantity(TransportMode mode, int passengers) {
        return mode == TransportMode.CAR ? 1 : passengers;
    }

    /**
     * Exécute une étape : déjà DONE, on renvoie sa référence ; sinon écrite STARTED, appelée, puis DONE ou FAILED.
     * {@code eventStep} (HOLD ou CONFIRM) déclenche l'événement StepCompleted / StepFailed, écrit dans la même
     * transaction que l'issue de l'étape ; null pour les étapes sans événement (devis, dossier, annulations).
     */
    private String step(String sagaId, String name, TransportMode mode, String eventStep, Supplier<String> action) {
        SagaStep step = steps.findBySagaIdAndStepName(sagaId, name).orElse(null);
        if (step != null && step.status() == SagaStepStatus.DONE) {
            return step.reference();
        }
        if (step == null) {
            step = new SagaStep(sagaId, name, mode, clock.instant());
        }
        step.start(clock.instant());
        steps.saveAndFlush(step);
        try {
            String reference = action.get();
            SagaEvent event = eventStep == null ? null
                : StepCompleted.of(sagaId, Tracing.currentTraceId(), eventStep, mode, reference);
            journal.stepDone(step, reference, clock.instant(), event);
            return reference;
        } catch (UpstreamException e) {
            journal.stepFailed(step, e.getMessage(), e.code(), clock.instant(), failedEvent(sagaId, eventStep, mode, e));
            throw e;
        } catch (RuntimeException e) {
            journal.stepFailed(step, e.toString(), null, clock.instant(), failedEvent(sagaId, eventStep, mode, e));
            throw e;
        }
    }

    private static SagaEvent failedEvent(String sagaId, String eventStep, TransportMode mode, RuntimeException e) {
        if (eventStep == null) {
            return null;
        }
        String reason = e.getMessage() == null || e.getMessage().isBlank() ? e.toString() : e.getMessage();
        reason = reason.substring(0, Math.min(reason.length(), 200));
        return StepFailed.of(sagaId, Tracing.currentTraceId(), eventStep, mode, reason);
    }
}
