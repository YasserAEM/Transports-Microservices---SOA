package ma.mobility.orchestrator;

import java.util.List;

/** Corps de {@code POST /v1/sagas} (voir docs/api/saga-v1.yaml). */
public record SagaRequest(List<String> offerIds, List<Passenger> passengers) {}
