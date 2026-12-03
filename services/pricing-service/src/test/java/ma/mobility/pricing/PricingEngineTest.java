package ma.mobility.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import ma.mobility.canonical.TransportMode;
import org.junit.jupiter.api.Test;

class PricingEngineTest {
    private final PricingEngine engine = new PricingEngine(800, 1500, 500, 5, 2);

    private static QuoteLineRequest line(String id, TransportMode mode, long price, int quantity) {
        return new QuoteLineRequest(id, mode, price, quantity);
    }

    private static QuoteRequest request(QuoteLineRequest... lines) {
        return new QuoteRequest(List.of(lines));
    }

    @Test
    void singleModeHasNoDiscountAndOneFeePerLine() {
        Pricing pricing = engine.price(request(line("CAR:V1", TransportMode.CAR, 12000, 2)));
        assertThat(pricing.subtotalMinor()).isEqualTo(24000);
        assertThat(pricing.feesMinor()).isEqualTo(500);
        assertThat(pricing.multimodal()).isFalse();
        assertThat(pricing.discountMinor()).isZero();
        assertThat(pricing.totalMinor()).isEqualTo(24500);
    }

    @Test
    void twoDifferentModesGetFivePercentOffTheSubtotalOnly() {
        Pricing pricing = engine.price(request(
            line("RAIL:T1", TransportMode.RAIL, 20000, 1), line("AIR:F1", TransportMode.AIR, 50000, 1)));
        assertThat(pricing.subtotalMinor()).isEqualTo(70000);
        assertThat(pricing.feesMinor()).isEqualTo(2300);
        assertThat(pricing.multimodal()).isTrue();
        assertThat(pricing.discountMinor()).isEqualTo(3500);
        assertThat(pricing.totalMinor()).isEqualTo(68800);
    }

    @Test
    void twoLinesOfTheSameModeAreNotMultimodal() {
        Pricing pricing = engine.price(request(
            line("CAR:V1", TransportMode.CAR, 12000, 1), line("CAR:V2", TransportMode.CAR, 9500, 1)));
        assertThat(pricing.multimodal()).isFalse();
        assertThat(pricing.feesMinor()).isEqualTo(1000);
        assertThat(pricing.totalMinor()).isEqualTo(21500 + 1000);
    }

    @Test
    void discountIsRoundedHalfUp() {
        // 5 % de 10010 = 500,5 : arrondi à 501.
        Pricing pricing = engine.price(request(
            line("CAR:V1", TransportMode.CAR, 10000, 1), line("RAIL:T1", TransportMode.RAIL, 10, 1)));
        assertThat(pricing.discountMinor()).isEqualTo(501);
        assertThat(pricing.totalMinor()).isEqualTo(10010 + 1300 - 501);
    }

    @Test
    void rejectsInvalidInput() {
        assertThatThrownBy(() -> engine.price(new QuoteRequest(List.of())))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.price(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.price(request(line("CAR:V1", TransportMode.CAR, 100, 0))))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.price(request(line("CAR:V1", TransportMode.CAR, 100, 10))))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.price(request(line("CAR:V1", TransportMode.CAR, -1, 1))))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.price(request(line("AIR:F1", TransportMode.CAR, 100, 1))))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.price(request(line("CAR:", TransportMode.CAR, 100, 1))))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.price(request(
            line("CAR:V1", TransportMode.CAR, 100, 1), line("CAR:V1", TransportMode.CAR, 100, 1))))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.price(request(new QuoteLineRequest("CAR:V1", TransportMode.CAR, null, 1))))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
