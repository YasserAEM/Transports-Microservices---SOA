package ma.mobility.orchestrator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:orchestrator-demo-header",
    "orchestrator.runner.enabled=false", "orchestrator.outbox.relay-enabled=false", "spring.profiles.active=demo"})
@AutoConfigureMockMvc
class SagaDemoHeaderTest {
    private static final String BODY =
        "{\"offerIds\":[\"RAIL:T1\"],\"passengers\":[{\"firstName\":\"Sara\",\"lastName\":\"Alami\"}]}";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SagaRepository repository;

    private MockHttpServletRequestBuilder start(String key, String failAt) {
        return post("/v1/sagas").contentType(MediaType.APPLICATION_JSON).content(BODY)
            .header("Idempotency-Key", key).header("X-Demo-Fail-At", failAt);
    }

    @Test
    void aValidDemoHeaderIsStoredWithTheSaga() throws Exception {
        String json = mvc.perform(start("demo-valid", "CONFIRM_AIR"))
            .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        String sagaId = JsonPath.read(json, "$.sagaId");

        assertEquals("CONFIRM_AIR", repository.findById(sagaId).orElseThrow().demoFailAt());
    }

    @Test
    void anInvalidDemoHeaderIsRejected() throws Exception {
        mvc.perform(start("demo-invalid", "EXPLODE_EVERYTHING"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
    }
}
