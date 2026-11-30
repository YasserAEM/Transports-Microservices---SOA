package ma.mobility.airbridge;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import ma.mobility.airbridge.soap.Flight;
import ma.mobility.canonical.Offer;
import ma.mobility.canonical.TransportMode;
import org.junit.jupiter.api.Test;

class AirProviderTest {
    private final AirSoapClient client = mock(AirSoapClient.class);
    private final AirProvider provider = new AirProvider(client);

    @Test
    void mapsLocalAndOffsetTimesAndOptionalArrival() {
        Flight flight = new Flight();
        flight.setFlightId("vol");
        flight.setOrigin("Rabat");
        flight.setDestination("Paris");
        flight.setDeparture("2026-11-15T09:00");
        flight.setArrival("2026-11-15T12:00:00.125+02:00");
        flight.setPriceMinor(55001);
        flight.setSeatsAvailable(3);
        when(client.search("Rabat", "Paris", "2026-11-15")).thenReturn(List.of(flight));
        String departure = LocalDateTime.parse(flight.getDeparture()).atZone(ZoneId.of("Africa/Casablanca"))
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        assertThat(provider.search("Rabat", "Paris", "2026-11-15")).containsExactly(
            new Offer("AIR:vol", TransportMode.AIR, "vol", "Rabat", "Paris",
                departure, flight.getArrival(), 55001, "MAD", 3));
        flight.setArrival(null);
        assertThat(provider.search("Rabat", "Paris", "2026-11-15").get(0).arrival()).isNull();
    }

    @Test
    void validatesAndStripsOfferPrefix() {
        assertThatIllegalArgumentException().isThrownBy(() -> provider.hold("RAIL:x", 1));
        assertThatIllegalArgumentException().isThrownBy(() -> provider.hold("AIR:", 1));
        assertThatIllegalArgumentException().isThrownBy(() -> provider.hold("AIR:x", 0));
        verifyNoInteractions(client);
        when(client.hold("x", 2)).thenReturn("hold");
        assertThat(provider.hold("AIR:x", 2)).isEqualTo("hold");
        provider.confirm("hold");
        provider.cancel("booking");
        verify(client).confirm("hold");
        verify(client).cancel("booking");
    }
}
