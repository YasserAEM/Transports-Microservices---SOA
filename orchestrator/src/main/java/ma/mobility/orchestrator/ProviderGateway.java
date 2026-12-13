package ma.mobility.orchestrator;

import ma.mobility.canonical.TransportMode;

/** Les trois opérateurs (rail, avion, autopartage) parlent le même contrat REST : provider-v1.yaml. */
interface ProviderGateway {
    String hold(TransportMode mode, String offerId, int quantity, String idempotencyKey);

    String confirm(TransportMode mode, String holdId, String idempotencyKey);

    /** {@code reference} : un holdId (avant confirmation) ou un bookingRef (après). Toujours idempotent. */
    void cancel(TransportMode mode, String reference);
}
