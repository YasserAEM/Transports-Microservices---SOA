package ma.mobility.events;

/** Les 5 événements de la saga, avec la clé de routage utilisée sur l'exchange {@link SagaEvent#EXCHANGE}. */
public enum EventType {
    SAGA_STARTED("saga.started"),
    STEP_COMPLETED("saga.step.completed"),
    STEP_FAILED("saga.step.failed"),
    BOOKING_CONFIRMED("booking.confirmed"),
    BOOKING_COMPENSATED("booking.compensated");

    private final String routingKey;

    EventType(String routingKey) {
        this.routingKey = routingKey;
    }

    public String routingKey() {
        return routingKey;
    }
}
