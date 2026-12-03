package ma.mobility.events;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/** Conversion des événements en JSON (et inversement) : le corps des messages publiés sur RabbitMQ. */
public final class EventCodec {
    private static final ObjectMapper MAPPER = new ObjectMapper()
        .registerModule(new JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private EventCodec() {
    }

    public static String toJson(SagaEvent event) {
        try {
            return MAPPER.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize " + event.eventType(), e);
        }
    }

    /** @throws IllegalArgumentException si le JSON est invalide, de type inconnu ou ne respecte pas le format */
    public static SagaEvent fromJson(String json) {
        try {
            return MAPPER.readValue(json, SagaEvent.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid event: " + e.getOriginalMessage(), e);
        }
    }
}
