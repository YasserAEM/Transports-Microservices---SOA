package ma.mobility.orchestrator;

import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import ma.mobility.events.EventCodec;
import ma.mobility.events.SagaEvent;
import ma.mobility.events.SagaStarted;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:orchestrator-controller",
    "orchestrator.runner.enabled=false", "orchestrator.outbox.relay-enabled=false"})
@AutoConfigureMockMvc
class SagaControllerTest {
    private static final String BODY =
        "{\"offerIds\":[\"RAIL:T1\"],\"passengers\":[{\"firstName\":\"Sara\",\"lastName\":\"Alami\"}]}";
    private static final String OTHER_BODY =
        "{\"offerIds\":[\"AIR:F9\"],\"passengers\":[{\"firstName\":\"Sara\",\"lastName\":\"Alami\"}]}";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SagaRepository repository;

    @Autowired
    private OutboxRepository outbox;

    private MockHttpServletRequestBuilder start(String key, String body) {
        MockHttpServletRequestBuilder request = post("/v1/sagas")
            .contentType(MediaType.APPLICATION_JSON).content(body);
        return key == null ? request : request.header("Idempotency-Key", key);
    }

    private String sagaIdOf(String key, String body) throws Exception {
        String json = mvc.perform(start(key, body)).andExpect(status().isAccepted())
            .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.sagaId");
    }

    @Test
    void acceptsARequestWithLocationAndSagaId() throws Exception {
        mvc.perform(start("key-accept", BODY))
            .andExpect(status().isAccepted())
            .andExpect(header().string("Location", startsWith("/v1/sagas/saga-")))
            .andExpect(jsonPath("$.sagaId").isNotEmpty());
    }

    @Test
    void replayingTheSameKeyReturnsTheSameSaga() throws Exception {
        assertEquals(sagaIdOf("key-replay", BODY), sagaIdOf("key-replay", BODY));
    }

    @Test
    void sameKeyWithAnotherRequestIsAConflict() throws Exception {
        sagaIdOf("key-conflict", BODY);
        mvc.perform(start("key-conflict", OTHER_BODY))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
    }

    @Test
    void missingKeyIsRejected() throws Exception {
        mvc.perform(start(null, BODY))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void emptyOfferListIsRejected() throws Exception {
        mvc.perform(start("key-empty", "{\"offerIds\":[],\"passengers\":[{\"firstName\":\"S\",\"lastName\":\"A\"}]}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void passengerWithoutLastNameIsRejected() throws Exception {
        mvc.perform(start("key-passenger", "{\"offerIds\":[\"RAIL:T1\"],\"passengers\":[{\"firstName\":\"S\"}]}"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void unreadableBodyIsRejected() throws Exception {
        mvc.perform(start("key-garbage", "{pas du json"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void aStartedSagaIsPending() throws Exception {
        String sagaId = sagaIdOf("key-status", BODY);
        mvc.perform(get("/v1/sagas/" + sagaId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sagaId").value(sagaId))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.dossierId").doesNotExist());
    }

    @Test
    void unknownSagaIsNotFound() throws Exception {
        mvc.perform(get("/v1/sagas/saga-inconnue"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void aSagaIsPersistedWithItsOriginalRequest() throws Exception {
        String sagaId = sagaIdOf("key-persist", BODY);
        SagaInstance saved = repository.findById(sagaId).orElseThrow();
        assertEquals(SagaStatus.PENDING, saved.status());
        assertTrue(saved.requestJson().contains("RAIL:T1"));
        assertEquals(sagaId, repository.findByIdempotencyKey("key-persist").orElseThrow().sagaId());
    }

    @Test
    void tooLongKeyIsRejected() throws Exception {
        mvc.perform(start("k".repeat(129), BODY))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }

    @Test
    void parallelRequestsWithTheSameKeyCreateOneSaga() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<String>> results = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                Callable<String> call = () -> sagaIdOf("key-parallel", BODY);
                results.add(pool.submit(call));
            }
            Set<String> ids = new HashSet<>();
            for (Future<String> result : results) {
                ids.add(result.get());
            }
            assertEquals(1, ids.size());
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void startingASagaRecordsOneSagaStartedEvent() throws Exception {
        String sagaId = sagaIdOf("key-event", BODY);
        sagaIdOf("key-event", BODY);

        List<SagaEvent> events = outbox.findAll().stream()
            .map(stored -> EventCodec.fromJson(stored.payload()))
            .filter(event -> event.sagaId().equals(sagaId))
            .toList();

        assertEquals(1, events.size());
        SagaStarted started = (SagaStarted) events.get(0);
        assertEquals(List.of("RAIL:T1"), started.offerIds());
    }

    @Test
    void theDemoHeaderIsIgnoredWithoutTheDemoProfile() throws Exception {
        String json = mvc.perform(start("key-demo-ignored", BODY).header("X-Demo-Fail-At", "CONFIRM_AIR"))
            .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        String sagaId = JsonPath.read(json, "$.sagaId");

        assertEquals(null, repository.findById(sagaId).orElseThrow().demoFailAt());
    }

    @Test
    void moreThanNinePassengersAreRejected() throws Exception {
        String passengers = String.join(",", java.util.Collections.nCopies(10, "{\"firstName\":\"S\",\"lastName\":\"A\"}"));
        mvc.perform(start("key-ten-passengers", "{\"offerIds\":[\"RAIL:T1\"],\"passengers\":[" + passengers + "]}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
}
