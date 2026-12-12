package ma.mobility.orchestrator;

import java.time.Instant;
import ma.mobility.events.SagaEvent;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Enregistre l'issue d'une étape et son événement (s'il y en a un) dans une seule transaction. */
@Component
class SagaJournal {
    private final SagaStepRepository steps;
    private final Outbox outbox;

    SagaJournal(SagaStepRepository steps, Outbox outbox) {
        this.steps = steps;
        this.outbox = outbox;
    }

    @Transactional
    void stepDone(SagaStep step, String reference, Instant now, SagaEvent event) {
        step.done(reference, now);
        steps.save(step);
        if (event != null) {
            outbox.record(event);
        }
    }

    @Transactional
    void stepFailed(SagaStep step, String error, String errorCode, Instant now, SagaEvent event) {
        step.fail(error, errorCode, now);
        steps.save(step);
        if (event != null) {
            outbox.record(event);
        }
    }
}
