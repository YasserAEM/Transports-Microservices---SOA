package ma.mobility.pricing;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:pricing-controller")
@AutoConfigureMockMvc
class QuoteControllerTest {
    @Autowired
    private MockMvc mvc;

    @Test
    void singleModeQuoteHasFeesAndNoDiscount() throws Exception {
        mvc.perform(quote("[{\"offerId\":\"CAR:V1\",\"mode\":\"CAR\",\"priceMinor\":12000,\"quantity\":2}]"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.currency").value("MAD"))
            .andExpect(jsonPath("$.subtotalMinor").value(24000))
            .andExpect(jsonPath("$.feesMinor").value(500))
            .andExpect(jsonPath("$.multimodal").value(false))
            .andExpect(jsonPath("$.discountMinor").value(0))
            .andExpect(jsonPath("$.totalMinor").value(24500))
            .andExpect(jsonPath("$.lines.length()").value(1))
            .andExpect(jsonPath("$.lines[0].lineTotalMinor").value(24000));
    }

    @Test
    void multimodalQuoteIsStoredAndReadBack() throws Exception {
        MvcResult created = mvc.perform(quote("[{\"offerId\":\"RAIL:T1\",\"mode\":\"RAIL\",\"priceMinor\":20000,"
                + "\"quantity\":1},{\"offerId\":\"AIR:F1\",\"mode\":\"AIR\",\"priceMinor\":50000,\"quantity\":1}]"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.multimodal").value(true))
            .andExpect(jsonPath("$.discountMinor").value(3500))
            .andExpect(jsonPath("$.totalMinor").value(68800))
            .andReturn();
        String quoteId = JsonPath.read(created.getResponse().getContentAsString(), "$.quoteId");

        mvc.perform(get("/v1/quotes/{id}", quoteId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.quoteId").value(quoteId))
            .andExpect(jsonPath("$.totalMinor").value(68800))
            .andExpect(jsonPath("$.lines.length()").value(2))
            .andExpect(jsonPath("$.lines[0].offerId").value("RAIL:T1"));
    }

    @Test
    void unknownQuoteIsNotFound() throws Exception {
        mvc.perform(get("/v1/quotes/{id}", "nope"))
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void invalidBodiesReturnCanonicalErrors() throws Exception {
        String[] bad = {
            "[]",
            "[{\"offerId\":\"CAR:V1\",\"mode\":\"CAR\",\"priceMinor\":100,\"quantity\":0}]",
            "[{\"offerId\":\"AIR:F1\",\"mode\":\"CAR\",\"priceMinor\":100,\"quantity\":1}]",
            "[{\"offerId\":\"CAR:V1\",\"mode\":\"BOAT\",\"priceMinor\":100,\"quantity\":1}]",
            "[{\"offerId\":\"CAR:V1\",\"mode\":\"CAR\",\"priceMinor\":-5,\"quantity\":1}]",
            "[{\"offerId\":\"CAR:V1\",\"mode\":\"CAR\",\"quantity\":1}]",
            "[{\"offerId\":\"CAR:V1\",\"mode\":\"CAR\",\"priceMinor\":100,\"quantity\":1.5}]",
            "[{\"offerId\":\"CAR:V1\",\"mode\":\"CAR\",\"priceMinor\":100,\"quantity\":1},"
                + "{\"offerId\":\"CAR:V1\",\"mode\":\"CAR\",\"priceMinor\":100,\"quantity\":1}]"
        };
        for (String offers : bad) {
            mvc.perform(quote(offers))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        }
        mvc.perform(post("/v1/quotes").contentType("application/json").content("{}"))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/v1/quotes").contentType("application/json").content("not json"))
            .andExpect(status().isBadRequest());
    }

    private static MockHttpServletRequestBuilder quote(String offersJson) {
        return post("/v1/quotes").contentType("application/json").content("{\"offers\":" + offersJson + "}");
    }
}
