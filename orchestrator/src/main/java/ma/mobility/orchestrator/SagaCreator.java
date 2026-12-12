package ma.mobility.orchestrator;

import java.util.List;
import ma.mobility.events.SagaStarted;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Crée une saga et son événement SagaStarted dans une seule transaction : l'un n'existe pas sans l'autre. */
@Component
class SagaCreator {
    private final SagaRepository sagas;
    private final Outbox outbox;

    SagaCreator(SagaRepository sagas, Outbox outbox) {
        this.sagas = sagas;
        this.outbox = outbox;
    }

    @Transactional
    SagaInstance create(SagaInstance saga, List<String> offerIds) {
        SagaInstance saved = sagas.saveAndFlush(saga);
        outbox.record(SagaStarted.of(saved.sagaId(), Tracing.currentTraceId(), offerIds));
        return saved;
    }
}
