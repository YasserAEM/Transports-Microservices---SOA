package ma.mobility.carsharing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:carsharing-controller")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class CarControllerTest {
    @Autowired
    private MockMvc mvc;

    @Autowired
    private VehicleRepository vehicles;

    @Test
    void searchReturnsCanonicalCarOffers() throws Exception {
        mvc.perform(search("Casablanca", "Rabat", "2026-11-15"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].offerId").value("CAR:V1"))
            .andExpect(jsonPath("$[0].mode").value("CAR"))
            .andExpect(jsonPath("$[0].providerRef").value("V1"))
            .andExpect(jsonPath("$[0].currency").value("MAD"))
            .andExpect(jsonPath("$[0].priceMinor").value(12000))
            .andExpect(jsonPath("$[0].available").value(3))
            .andExpect(jsonPath("$[0].departure").value(expectedDeparture()));
        mvc.perform(search("Casablanca", "Rabat", "2026-11-16"))
            .andExpect(status().isOk()).andExpect(content().json("[]"));
    }

    @Test
    void reservationLifecycleIsIdempotentAndRestoresStock() throws Exception {
        MvcResult held = mvc.perform(hold("CAR:V1", 2).header("Idempotency-Key", "key-1"))
            .andExpect(status().isOk()).andReturn();
        String holdId = field(held, "holdId");
        assertThat(stock("V1")).isEqualTo(1);

        // Rejouer la même clé renvoie le même holdId sans retirer de stock une seconde fois.
        mvc.perform(hold("CAR:V1", 2).header("Idempotency-Key", "key-1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.holdId").value(holdId));
        assertThat(stock("V1")).isEqualTo(1);

        // La même clé avec d'autres paramètres est un conflit.
        mvc.perform(hold("CAR:V1", 1).header("Idempotency-Key", "key-1"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));

        MvcResult confirmed = mvc.perform(post("/v1/holds/{id}/confirm", holdId))
            .andExpect(status().isOk()).andReturn();
        String bookingRef = field(confirmed, "bookingRef");
        mvc.perform(post("/v1/holds/{id}/confirm", holdId).header("Idempotency-Key", "other"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.bookingRef").value(bookingRef));

        // Après confirmation, l'ancien holdId est inconnu : 204 sans libérer la réservation.
        cancel(holdId);
        assertThat(stock("V1")).isEqualTo(1);

        cancel(bookingRef);
        assertThat(stock("V1")).isEqualTo(3);
        cancel(bookingRef);
        assertThat(stock("V1")).isEqualTo(3);
    }

    @Test
    void cancellingAnActiveHoldByHoldIdFreesTheVehicles() throws Exception {
        MvcResult held = mvc.perform(hold("CAR:V3", 2).header("Idempotency-Key", "key-2"))
            .andExpect(status().isOk()).andReturn();
        assertThat(stock("V3")).isZero();
        String holdId = field(held, "holdId");

        cancel(holdId);
        cancel(holdId);
        assertThat(stock("V3")).isEqualTo(2);
        mvc.perform(post("/v1/holds/{id}/confirm", holdId))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_AVAILABLE"));
    }

    @Test
    void refusesWhenStockIsInsufficientAndRetainsTheRefusal() throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            mvc.perform(hold("CAR:V5", 2).header("Idempotency-Key", "too-many"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOT_AVAILABLE"));
        }
        mvc.perform(hold("CAR:UNKNOWN", 1).header("Idempotency-Key", "unknown"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_AVAILABLE"));
        assertThat(stock("V5")).isEqualTo(1);
    }

    @Test
    void cancelOfAnUnknownReferenceIsNoContent() throws Exception {
        cancel("never-heard-of-it");
        mvc.perform(post("/v1/holds/{id}/confirm", "never-heard-of-it"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_AVAILABLE"));
    }

    @Test
    void invalidRequestsReturnCanonicalErrors() throws Exception {
        mvc.perform(search("Casablanca", "Rabat", "2026-02-30"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        mvc.perform(search("Casablanca", "Rabat", "15/11/2026")).andExpect(status().isBadRequest());
        mvc.perform(hold("CAR:V1", 1)).andExpect(status().isBadRequest());
        mvc.perform(hold("CAR:V1", 1).header("Idempotency-Key", "  ")).andExpect(status().isBadRequest());
        mvc.perform(hold("AIR:F1", 1).header("Idempotency-Key", "wrong-mode"))
            .andExpect(status().isBadRequest());
        mvc.perform(hold("CAR:V1", 0).header("Idempotency-Key", "zero"))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/v1/holds").header("Idempotency-Key", "fractional")
                .contentType("application/json").content("{\"offerId\":\"CAR:V1\",\"quantity\":1.5}"))
            .andExpect(status().isBadRequest());
        assertThat(stock("V1")).isEqualTo(3);
    }

    /** Même calcul que le service : le décalage dépend des données de fuseaux du JDK. */
    private static String expectedDeparture() {
        return ZonedDateTime.of(LocalDate.of(2026, 11, 15), LocalTime.of(8, 0),
            ZoneId.of("Africa/Casablanca")).toOffsetDateTime()
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    private int stock(String vehicleId) {
        return vehicles.findById(vehicleId).orElseThrow().getAvailable();
    }

    private void cancel(String reference) throws Exception {
        mvc.perform(post("/v1/bookings/{reference}/cancel", reference))
            .andExpect(status().isNoContent()).andExpect(content().string(""));
    }

    private static String field(MvcResult result, String name) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$." + name);
    }

    private static MockHttpServletRequestBuilder search(String origin, String destination, String date) {
        return get("/v1/offers").param("origin", origin).param("destination", destination)
            .param("date", date);
    }

    private static MockHttpServletRequestBuilder hold(String offerId, int quantity) {
        return post("/v1/holds").contentType("application/json")
            .content("{\"offerId\":\"" + offerId + "\",\"quantity\":" + quantity + "}");
    }
}
