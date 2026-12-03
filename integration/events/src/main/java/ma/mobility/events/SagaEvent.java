package ma.mobility.events;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.time.Instant;

/**
 * Format commun des événements de saga publiés sur RabbitMQ. Chaque événement porte :
 * <ul>
 *   <li>{@code eventId} : identifiant unique, clé de dédoublonnage des consommateurs ;</li>
 *   <li>{@code sagaId} : la saga concernée ;</li>
 *   <li>{@code traceId} : identifiant de trace OpenTelemetry, pour relier l'événement à sa trace (peut être
 *       {@code null} hors d'une trace) ;</li>
 *   <li>{@code timestamp} : instant de création, en UTC.</li>
 * </ul>
 * En JSON, le champ {@code type} indique l'événement (le nom de la classe, par exemple {@code BookingConfirmed}).
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = SagaStarted.class, name = "SagaStarted"),
    @JsonSubTypes.Type(value = StepCompleted.class, name = "StepCompleted"),
    @JsonSubTypes.Type(value = StepFailed.class, name = "StepFailed"),
    @JsonSubTypes.Type(value = BookingConfirmed.class, name = "BookingConfirmed"),
    @JsonSubTypes.Type(value = BookingCompensated.class, name = "BookingCompensated")
})
public sealed interface SagaEvent
    permits SagaStarted, StepCompleted, StepFailed, BookingConfirmed, BookingCompensated {

    /** Exchange (de type topic) sur lequel tous les événements sont publiés. */
    String EXCHANGE = "mobility.events";

    String eventId();

    String sagaId();

    String traceId();

    Instant timestamp();

    EventType eventType();

    default String routingKey() {
        return eventType().routingKey();
    }
}
