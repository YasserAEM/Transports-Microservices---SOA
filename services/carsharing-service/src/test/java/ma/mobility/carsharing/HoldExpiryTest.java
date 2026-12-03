package ma.mobility.carsharing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import ma.mobility.canonical.MobilityProvider;
import ma.mobility.idempotency.BusinessRejection;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:carsharing-expiry")
class HoldExpiryTest {
    @TestConfiguration
    static class TestClockConfiguration {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }
    }

    static class MutableClock extends Clock {
        private volatile Instant now = Instant.parse("2026-11-15T07:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Autowired
    private MobilityProvider provider;

    @Autowired
    private MutableClock clock;

    @Autowired
    private VehicleRepository vehicles;

    @Test
    void anExpiredHoldReturnsItsVehiclesAndCanNoLongerBeConfirmed() {
        String holdId = provider.hold("CAR:V4", 2);
        assertThat(vehicles.findById("V4").orElseThrow().getAvailable()).isZero();
        assertThatThrownBy(() -> provider.hold("CAR:V4", 1)).isInstanceOf(BusinessRejection.class);

        clock.advance(Duration.ofMinutes(11));

        // La recherche libère les maintiens expirés.
        var offers = provider.search("Casablanca", "Marrakech", "2026-11-15");
        assertThat(offers).hasSize(1);
        assertThat(offers.get(0).available()).isEqualTo(2);
        assertThatThrownBy(() -> provider.confirm(holdId)).isInstanceOf(BusinessRejection.class);
        // Annuler un maintien expiré reste sans effet et sans erreur.
        provider.cancel(holdId);
        assertThat(vehicles.findById("V4").orElseThrow().getAvailable()).isEqualTo(2);
    }

    @Test
    void aHoldConfirmedInTimeSurvivesTheExpiryWindow() {
        String holdId = provider.hold("CAR:V5", 1);
        clock.advance(Duration.ofMinutes(9));
        String bookingRef = provider.confirm(holdId);

        clock.advance(Duration.ofMinutes(30));
        var offers = provider.search("Rabat", "Tanger", "2026-11-15");
        assertThat(offers).hasSize(1);
        assertThat(offers.get(0).available()).isZero();
        assertThat(provider.confirm(holdId)).isEqualTo(bookingRef);

        provider.cancel(bookingRef);
        assertThat(vehicles.findById("V5").orElseThrow().getAvailable()).isEqualTo(1);
    }
}
