package ma.mobility.booking;

import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:booking-controller",
    "booking.outbox.relay-enabled=false"})
@AutoConfigureMockMvc
class DossierControllerTest {
    private static final String LINES = "[{\"mode\":\"RAIL\",\"holdId\":\"H-RAIL-1\",\"bookingRef\":\"BR-RAIL-1\"},"
        + "{\"mode\":\"CAR\",\"holdId\":\"H-CAR-1\"}]";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private DossierRepository dossiers;

    @Autowired
    private OutboxRepository outbox;

    @Test
    void createsDossierAndReadsItBack() throws Exception {
        MvcResult created = mvc.perform(dossier("saga-create", 38000, LINES))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.sagaId").value("saga-create"))
            .andExpect(jsonPath("$.status").value("CONFIRMED"))
            .andExpect(jsonPath("$.currency").value("MAD"))
            .andExpect(jsonPath("$.totalMinor").value(38000))
            .andExpect(jsonPath("$.lines.length()").value(2))
            .andExpect(jsonPath("$.lines[0].mode").value("RAIL"))
            .andExpect(jsonPath("$.lines[0].holdId").value("H-RAIL-1"))
            .andExpect(jsonPath("$.lines[0].bookingRef").value("BR-RAIL-1"))
            .andExpect(jsonPath("$.lines[1].mode").value("CAR"))
            .andExpect(jsonPath("$.lines[1].bookingRef").value(nullValue()))
            .andReturn();
        String dossierId = JsonPath.read(created.getResponse().getContentAsString(), "$.dossierId");

        mvc.perform(get("/v1/dossiers/{id}", dossierId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.dossierId").value(dossierId))
            .andExpect(jsonPath("$.sagaId").value("saga-create"))
            .andExpect(jsonPath("$.totalMinor").value(38000))
            .andExpect(jsonPath("$.lines.length()").value(2))
            .andExpect(jsonPath("$.lines[0].holdId").value("H-RAIL-1"))
            .andExpect(jsonPath("$.lines[1].holdId").value("H-CAR-1"));
    }

    @Test
    void replayingTheSameSagaReturnsTheSameDossier() throws Exception {
        MvcResult first = mvc.perform(dossier("saga-replay", 38000, LINES))
            .andExpect(status().isCreated()).andReturn();
        String dossierId = JsonPath.read(first.getResponse().getContentAsString(), "$.dossierId");
        long countAfterFirst = dossiers.count();

        mvc.perform(dossier("saga-replay", 38000, LINES))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.dossierId").value(dossierId));
        mvc.perform(dossier("saga-replay", 38000, LINES))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.dossierId").value(dossierId));

        assertEquals(countAfterFirst, dossiers.count());
    }

    @Test
    void sameSagaWithOtherContentIsAConflict() throws Exception {
        mvc.perform(dossier("saga-conflict", 38000, LINES)).andExpect(status().isCreated());

        mvc.perform(dossier("saga-conflict", 99999, LINES))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        mvc.perform(dossier("saga-conflict", 38000, "[{\"mode\":\"AIR\",\"holdId\":\"H-AIR-9\"}]"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        mvc.perform(post("/v1/dossiers").contentType("application/json").content(
                "{\"sagaId\":\"saga-conflict\",\"status\":\"CANCELLED\",\"totalMinor\":38000,\"lines\":" + LINES + "}"))
            .andExpect(status().isConflict());

        mvc.perform(get("/v1/dossiers").param("sagaId", "saga-conflict"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalMinor").value(38000))
            .andExpect(jsonPath("$.status").value("CONFIRMED"));
    }

    @Test
    void statusCanBeGivenExplicitly() throws Exception {
        mvc.perform(post("/v1/dossiers").contentType("application/json").content(
                "{\"sagaId\":\"saga-pending\",\"status\":\"PENDING\",\"totalMinor\":100,\"lines\":" + LINES + "}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void aConfirmedDossierRecordsOneBookingConfirmedEvent() throws Exception {
        MvcResult created = mvc.perform(dossier("saga-event", 38000, LINES)).andExpect(status().isCreated()).andReturn();
        String dossierId = JsonPath.read(created.getResponse().getContentAsString(), "$.dossierId");

        assertEquals(1, eventsOf("saga-event").size());
        OutboxEvent event = eventsOf("saga-event").get(0);
        assertEquals("booking.confirmed", event.routingKey());
        assertTrue(event.payload().contains("\"type\":\"BookingConfirmed\""));
        assertTrue(event.payload().contains(dossierId));
        assertTrue(event.payload().contains("\"totalMinor\":38000"));
        assertFalse(event.isPublished());

        // Un rejeu et un conflit ne publient rien de plus.
        mvc.perform(dossier("saga-event", 38000, LINES)).andExpect(status().isOk());
        mvc.perform(dossier("saga-event", 1, LINES)).andExpect(status().isConflict());
        assertEquals(1, eventsOf("saga-event").size());
    }

    @Test
    void aCancelledDossierRecordsABookingCompensatedEvent() throws Exception {
        mvc.perform(post("/v1/dossiers").contentType("application/json").content(
                "{\"sagaId\":\"saga-cancelled\",\"status\":\"CANCELLED\",\"totalMinor\":100,\"lines\":" + LINES + "}"))
            .andExpect(status().isCreated());

        assertEquals(1, eventsOf("saga-cancelled").size());
        assertEquals("booking.compensated", eventsOf("saga-cancelled").get(0).routingKey());
    }

    @Test
    void aPendingDossierRecordsNoEvent() throws Exception {
        mvc.perform(post("/v1/dossiers").contentType("application/json").content(
                "{\"sagaId\":\"saga-waiting\",\"status\":\"PENDING\",\"totalMinor\":100,\"lines\":" + LINES + "}"))
            .andExpect(status().isCreated());

        assertTrue(eventsOf("saga-waiting").isEmpty());
    }

    private List<OutboxEvent> eventsOf(String sagaId) {
        return outbox.findAll().stream().filter(event -> event.payload().contains("\"" + sagaId + "\"")).toList();
    }

    @Test
    void dossierCanBeFoundBySaga() throws Exception {
        MvcResult created = mvc.perform(dossier("saga-lookup", 500, LINES))
            .andExpect(status().isCreated()).andReturn();
        String dossierId = JsonPath.read(created.getResponse().getContentAsString(), "$.dossierId");

        mvc.perform(get("/v1/dossiers").param("sagaId", "saga-lookup"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.dossierId").value(dossierId));
        mvc.perform(get("/v1/dossiers").param("sagaId", "saga-nobody"))
            .andExpect(status().isNotFound());
        mvc.perform(get("/v1/dossiers"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void unknownDossierIsNotFound() throws Exception {
        mvc.perform(get("/v1/dossiers/{id}", "inconnu"))
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void invalidBodiesReturnCanonicalErrors() throws Exception {
        String saga = "\"sagaId\":\"saga-bad\"";
        String total = "\"totalMinor\":100";
        String lines = "\"lines\":" + LINES;
        String[] bad = {
            "{}",
            raw(total, lines),
            raw("\"sagaId\":\"   \"", total, lines),
            raw("\"sagaId\":\"" + "x".repeat(65) + "\"", total, lines),
            raw(saga, lines),
            raw(saga, "\"totalMinor\":-1", lines),
            raw(saga, "\"totalMinor\":1.5", lines),
            raw(saga, total),
            raw(saga, total, "\"lines\":[]"),
            raw(saga, total, "\"lines\":[{\"mode\":\"RAIL\"}]"),
            raw(saga, total, "\"lines\":[{\"mode\":\"RAIL\",\"holdId\":\" \"}]"),
            raw(saga, total, "\"lines\":[{\"holdId\":\"H1\"}]"),
            raw(saga, total, "\"lines\":[{\"mode\":\"BOAT\",\"holdId\":\"H1\"}]"),
            raw(saga, total, "\"lines\":[{\"mode\":\"RAIL\",\"holdId\":\"H1\",\"bookingRef\":\"\"}]"),
            raw(saga, total, "\"lines\":[{\"mode\":\"RAIL\",\"holdId\":\"H1\"},{\"mode\":\"AIR\",\"holdId\":\"H1\"}]"),
            raw(saga, total, lines, "\"status\":\"DONE\"")
        };
        for (String body : bad) {
            mvc.perform(post("/v1/dossiers").contentType("application/json").content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        mvc.perform(post("/v1/dossiers").contentType("application/json").content("not json"))
            .andExpect(status().isBadRequest());
        assertEquals(0, dossiers.findBySagaId("saga-bad").stream().count());
    }

    private static String raw(String... fields) {
        return "{" + String.join(",", fields) + "}";
    }

    private static MockHttpServletRequestBuilder dossier(String sagaId, long totalMinor, String linesJson) {
        return post("/v1/dossiers").contentType("application/json").content(
            "{\"sagaId\":\"" + sagaId + "\",\"totalMinor\":" + totalMinor + ",\"lines\":" + linesJson + "}");
    }
}
