package ma.mobility.orchestrator;

import java.util.List;
import ma.mobility.canonical.Offer;

/**
 * Corps de {@code POST /v1/sagas} (voir docs/api/saga-v1.yaml). {@code offers} est rempli par la gateway à partir
 * des offres renvoyées à la recherche : le client ne fournit jamais un prix.
 */
public record SagaRequest(List<String> offerIds, List<Passenger> passengers, List<Offer> offers) {}
