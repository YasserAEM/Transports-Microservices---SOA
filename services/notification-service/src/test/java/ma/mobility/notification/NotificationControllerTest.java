package ma.mobility.notification;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ma.mobility.events.BookingConfirmed;
import ma.mobility.events.EventCodec;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:notification-controller",
    "spring.rabbitmq.listener.simple.auto-startup=false"})
@AutoConfigureMockMvc
class NotificationControllerTest {
    @Autowired
    private MockMvc mvc;

    @Autowired
    private NotificationProcessor processor;

    @Test
    void notificationsAreListedBySaga() throws Exception {
        processor.process(EventCodec.toJson(BookingConfirmed.of("saga-api", "trace-api", "d-api", 24500)));

        mvc.perform(get("/v1/notifications").param("sagaId", "saga-api"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].sagaId").value("saga-api"))
            .andExpect(jsonPath("$[0].type").value("BOOKING_CONFIRMED"))
            .andExpect(jsonPath("$[0].traceId").value("trace-api"));
        mvc.perform(get("/v1/notifications").param("sagaId", "saga-unknown"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/v1/notifications"))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].sagaId").value("saga-api"));
    }
}
