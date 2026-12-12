package ma.mobility.orchestrator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.ArrayList;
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
import org.springframework.stereotype.Component;

/**
 * Exécute une saga : devis, holds, confirms, puis création du dossier. Chaque étape est écrite en base avant l'appel
 * distant et après la réponse, avec une clé d'idempotence stable ({@code sagaId:ÉTAPE:offerId}) : rejouer une saga
 * interrompue ne produit jamais un second hold ni un second dossier.
 *
 * ÉTAPE 5 : seul le chemin nominal existe. Un échec arrête la saga en FAILED, sans compensation (étape 7).
 */
@Component
class SagaRunner {
    private static final Logger log = LoggerFactory.getLogger(SagaRunner.class);

    private final SagaRepository sagas;
    private final SagaStepRepository steps;
    private final SagaJournal journal;
    private final ProviderGateway providers;
    private final PricingGateway pricing;
    private final BookingGateway booking;
    private final ObjectMapper mapper;
    private final ExecutorService executor;
    private final Clock clock;
    private final boolean enabled;
    private final Set<String> running = ConcurrentHashMap.newKeySet();

    SagaRunner(SagaRepository sagas, SagaStepRepository steps, SagaJournal journal, ProviderGateway providers,
               PricingGateway pricing, BookingGateway booking, ObjectMapper mapper, ExecutorService sagaExecutor, Clock clock,
               @Value("${orchestrator.runner.enabled:true}") boolean enabled) {
        this.sagas = sagas;
        this.steps = steps;
        this.journal = journal;
        this.providers = providers;
        this.pricing = pricing;
        this.booking = booking;
        this.mapper = mapper;
        this.executor = sagaExecutor;
        this.clock = clock;
        this.enabled = enabled;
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
        try {
            SagaRequest request = mapper.readValue(saga.requestJson(), SagaRequest.class);
            List<Offer> offers = selectOffers(request);
            int passengers = request.passengers().size();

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
                    () -> providers.hold(offer.mode(), offer.offerId(), quantity(offer.mode(), passengers),
                        sagaId + ":HOLD:" + offer.offerId())));
            }

            Map<String, String> bookings = new LinkedHashMap<>();
            for (Offer offer : offers) {
                bookings.put(offer.offerId(), step(sagaId, "CONFIRM:" + offer.offerId(), offer.mode(), "CONFIRM",
                    () -> providers.confirm(offer.mode(), holds.get(offer.offerId()),
                        sagaId + ":CONFIRM:" + offer.offerId())));
            }

            List<DossierLineView> lines = new ArrayList<>();
            for (Offer offer : offers) {
                lines.add(new DossierLineView(offer.mode(), holds.get(offer.offerId()), bookings.get(offer.offerId())));
            }
            String dossierId = step(sagaId, "DOSSIER", null, null, () -> booking.createDossier(sagaId, total, lines));

            saga.markConfirmed(dossierId, clock.instant());
            sagas.save(saga);
            log.info("Saga {} confirmée, dossier {}", sagaId, dossierId);
        } catch (SagaAbortException | UpstreamException e) {
            fail(saga, e.getMessage());
        } catch (JsonProcessingException e) {
            fail(saga, "demande illisible");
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
     * transaction que l'issue de l'étape ; null pour les étapes sans fournisseur (devis, dossier).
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
        } catch (UpstreamException | SagaAbortException e) {
            journal.stepFailed(step, e.getMessage(), clock.instant(), failedEvent(sagaId, eventStep, mode, e));
            throw e;
        } catch (RuntimeException e) {
            journal.stepFailed(step, e.toString(), clock.instant(), failedEvent(sagaId, eventStep, mode, e));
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
