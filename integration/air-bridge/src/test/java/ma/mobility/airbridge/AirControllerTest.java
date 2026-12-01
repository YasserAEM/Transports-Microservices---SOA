package ma.mobility.airbridge;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.List;
import ma.mobility.canonical.MobilityProvider;
import org.junit.jupiter.api.Test;
import org.springframework.ws.client.WebServiceIOException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:air")
@AutoConfigureMockMvc
class AirControllerTest {
    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private MobilityProvider provider;

    @Test
    void servesCanonicalResponsesForTheReservationLifecycle() throws Exception {
        when(provider.search("Casablanca", "Rabat", "2026-11-15")).thenReturn(List.of());
        when(provider.hold("AIR:trip", 1)).thenReturn("hold");
        when(provider.confirm("hold")).thenReturn("booking");

        mvc.perform(search("2026-11-15")).andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(hold().header("Idempotency-Key", "key"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.holdId").value("hold"));
        mvc.perform(post("/v1/holds/hold/confirm"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.bookingRef").value("booking"));
        for (String reference : List.of("booking", "booking", "hold")) {
            mvc.perform(post("/v1/bookings/{reference}/cancel", reference))
                .andExpect(status().isNoContent()).andExpect(content().string(""));
        }
        verify(provider, times(2)).cancel("booking");
        verify(provider).cancel("hold");
    }

    @Test
    void invalidRequestsReturnCanonicalErrors() throws Exception {
        mvc.perform(search("2026-02-30"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(search("2026-11-15T07:30:00+01:00")).andExpect(status().isBadRequest());
        mvc.perform(hold()).andExpect(status().isBadRequest());
        mvc.perform(hold().header("Idempotency-Key", "  ")).andExpect(status().isBadRequest());
        mvc.perform(post("/v1/holds").header("Idempotency-Key", "key").contentType("application/json")
                .content("{\"offerId\":\"AIR:trip\",\"quantity\":1.5}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(provider);
    }

    @Test
    void translatesBusinessAndConnectivityErrors() throws Exception {
        when(provider.hold("AIR:trip", 1)).thenThrow(new AirNotAvailableException("No seats"));
        when(provider.search("Casablanca", "Rabat", "2026-11-15")).thenThrow(new WebServiceIOException("Offline"));

        mvc.perform(hold().header("Idempotency-Key", "refused"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("NOT_AVAILABLE"))
            .andExpect(jsonPath("$.message").value("No seats"));
        mvc.perform(search("2026-11-15")).andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("PROVIDER_UNAVAILABLE"))
            .andExpect(jsonPath("$.message").isString());
    }

    @Test
    void repeatedTimeoutReturnsUncertainWithoutDispatchAndCancelReportsOutage() throws Exception {
        when(provider.confirm("lost")).thenThrow(new WebServiceIOException("Reply lost"));
        doThrow(new WebServiceIOException("Reply lost")).when(provider).cancel("unreachable");
        for (String callerKey : List.of("first", "repeat")) {
            mvc.perform(post("/v1/holds/lost/confirm").header("Idempotency-Key", callerKey))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("OUTCOME_UNCERTAIN"));
        }
        verify(provider).confirm("lost");
        mvc.perform(post("/v1/bookings/unreachable/cancel"))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("PROVIDER_UNAVAILABLE"));
    }

    private static MockHttpServletRequestBuilder search(String date) {
        return get("/v1/offers").param("origin", "Casablanca").param("destination", "Rabat")
            .param("date", date);
    }

    private static MockHttpServletRequestBuilder hold() {
        return post("/v1/holds").contentType("application/json")
            .content("{\"offerId\":\"AIR:trip\",\"quantity\":1}");
    }
}
