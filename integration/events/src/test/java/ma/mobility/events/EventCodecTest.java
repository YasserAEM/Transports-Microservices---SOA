package ma.mobility.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import ma.mobility.canonical.TransportMode;
import org.junit.jupiter.api.Test;

class EventCodecTest {
    private static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";

    private static List<SagaEvent> oneOfEach() {
        return List.of(
            SagaStarted.of("saga-1", TRACE, List.of("RAIL:T1", "CAR:V1")),
            StepCompleted.of("saga-1", TRACE, "HOLD", TransportMode.RAIL, "H-RAIL-1"),
            StepFailed.of("saga-1", TRACE, "CONFIRM", TransportMode.AIR, "NOT_AVAILABLE"),
            BookingConfirmed.of("saga-1", TRACE, "dossier-1", 113950),
            BookingCompensated.of("saga-1", null, "air hold failed"));
    }

    @Test
    void everyEventSurvivesAJsonRoundTrip() {
        for (SagaEvent event : oneOfEach()) {
            SagaEvent back = EventCodec.fromJson(EventCodec.toJson(event));
            assertThat(back).isEqualTo(event);
            assertThat(back).isInstanceOf(event.getClass());
        }
    }

    @Test
    void jsonCarriesTheCommonEnvelopeAndTheTypeName() throws Exception {
        ObjectMapper reader = new ObjectMapper();
        for (SagaEvent event : oneOfEach()) {
            JsonNode json = reader.readTree(EventCodec.toJson(event));
            assertThat(json.get("type").asText()).isEqualTo(event.getClass().getSimpleName());
            assertThat(json.get("eventId").asText()).isEqualTo(event.eventId());
            assertThat(json.get("sagaId").asText()).isEqualTo("saga-1");
            assertThat(json.has("traceId")).isTrue();
            assertThat(json.get("timestamp").asText()).matches("\\d{4}-\\d{2}-\\d{2}T.*Z");
        }
    }

    @Test
    void eventIdsAreUniqueAndRoutingKeysAreDistinct() {
        Set<String> ids = new HashSet<>();
        Set<String> keys = new HashSet<>();
        for (SagaEvent event : oneOfEach()) {
            ids.add(event.eventId());
            keys.add(event.routingKey());
        }
        assertThat(ids).hasSize(5);
        assertThat(keys).hasSize(5);
        assertThat(EnumSet.allOf(EventType.class)).hasSize(5);
        assertThat(SagaEvent.EXCHANGE).isEqualTo("mobility.events");
        assertThat(BookingConfirmed.of("s", null, "d", 0).routingKey()).isEqualTo("booking.confirmed");
    }

    @Test
    void bookingConfirmedKeepsItsBusinessFields() {
        BookingConfirmed confirmed = (BookingConfirmed) EventCodec.fromJson(
            "{\"type\":\"BookingConfirmed\",\"eventId\":\"e-1\",\"sagaId\":\"saga-9\",\"traceId\":null,"
                + "\"timestamp\":\"2026-12-03T10:15:30Z\",\"dossierId\":\"d-9\",\"totalMinor\":24500}");
        assertThat(confirmed.dossierId()).isEqualTo("d-9");
        assertThat(confirmed.totalMinor()).isEqualTo(24500);
        assertThat(confirmed.traceId()).isNull();
        assertThat(confirmed.timestamp()).isEqualTo(Instant.parse("2026-12-03T10:15:30Z"));
    }

    @Test
    void invalidEventsAreRejected() {
        Instant now = Instant.now();
        assertThatThrownBy(() -> new BookingConfirmed("e", " ", TRACE, now, "d", 1))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BookingConfirmed("", "s", TRACE, now, "d", 1))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BookingConfirmed("e", "s", TRACE, null, "d", 1))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BookingConfirmed("e", "s", TRACE, now, "d", -1))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SagaStarted.of("s", TRACE, List.of()))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StepCompleted.of("s", TRACE, "HOLD", null, "ref"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void malformedJsonIsRejectedWithAnIllegalArgument() {
        assertThatThrownBy(() -> EventCodec.fromJson("not json")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EventCodec.fromJson("{\"type\":\"Unknown\",\"eventId\":\"e\"}"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EventCodec.fromJson("{\"eventId\":\"e\",\"sagaId\":\"s\"}"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EventCodec.fromJson(
            "{\"type\":\"BookingCompensated\",\"eventId\":\"e\",\"sagaId\":\"s\","
                + "\"timestamp\":\"2026-12-03T10:15:30Z\"}"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
