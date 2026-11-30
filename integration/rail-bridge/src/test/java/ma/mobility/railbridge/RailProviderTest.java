package ma.mobility.railbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import ma.mobility.canonical.Offer;
import ma.mobility.canonical.TransportMode;
import mobility.rail.NotAvailable;
import mobility.rail.RailBooking;
import mobility.rail.Trip;
import org.junit.jupiter.api.Test;

class RailProviderTest {
    private final RailBooking booking = mock(RailBooking.class);
    private final RailCorbaClient client = mock(RailCorbaClient.class);
    private final RailProvider provider = new RailProvider(client);

    @Test
    void mapsLegacyOfferToCanonicalModel() {
        when(client.booking()).thenReturn(booking);
        when(booking.search("Casablanca", "Rabat", "2026-11-15")).thenReturn(new Trip[] {
            new Trip("trip", "Casablanca", "Rabat", "2026-11-15T07:30:00",
                "2026-11-15T08:25:00", 8000, 120)
        });

        List<Offer> offers = provider.search("Casablanca", "Rabat", "2026-11-15");
        assertThat(offers).hasSize(1);
        Offer offer = offers.get(0);
        assertThat(offer.offerId()).isEqualTo("RAIL:trip");
        assertThat(offer.providerRef()).isEqualTo("trip");
        assertThat(offer.mode()).isEqualTo(TransportMode.RAIL);
        assertThat(offer.origin()).isEqualTo("Casablanca");
        assertThat(offer.destination()).isEqualTo("Rabat");
        assertThat(offer.priceMinor()).isEqualTo(8000);
        assertThat(offer.currency()).isEqualTo("MAD");
        assertThat(offer.available()).isEqualTo(120);
        assertRailTimestamp(offer.departure(), "2026-11-15T07:30:00");
        assertRailTimestamp(offer.arrival(), "2026-11-15T08:25:00");
    }

    @Test
    void stripsOnlyCanonicalOfferPrefixAndPreservesReservationReferences() throws Exception {
        when(client.booking()).thenReturn(booking);
        when(booking.hold("RAIL-CAS-RAB-0730", 2)).thenReturn("hold");
        when(booking.confirm("hold")).thenReturn("booking");

        assertThat(provider.hold("RAIL:RAIL-CAS-RAB-0730", 2)).isEqualTo("hold");
        assertThat(provider.confirm("hold")).isEqualTo("booking");
        provider.cancel("hold");
        provider.cancel("booking");
        verify(booking).cancel("hold");
        verify(booking).cancel("booking");
    }

    @Test
    void rejectsInvalidHoldsBeforeCallingCorba() {
        assertThatIllegalArgumentException().isThrownBy(() -> provider.hold("AIR:trip", 1));
        assertThatIllegalArgumentException().isThrownBy(() -> provider.hold("RAIL:", 1));
        assertThatIllegalArgumentException().isThrownBy(() -> provider.hold("RAIL:trip", 0));
        verifyNoInteractions(client);
    }

    @Test
    void translatesBusinessErrorsFromHoldAndConfirm() throws Exception {
        when(client.booking()).thenReturn(booking);
        when(booking.hold("trip", 2)).thenThrow(new NotAvailable("No seats"));
        when(booking.confirm("expired")).thenThrow(new NotAvailable("Expired"));

        assertThatThrownBy(() -> provider.hold("RAIL:trip", 2))
            .isInstanceOf(RailNotAvailableException.class).hasMessage("No seats");
        assertThatThrownBy(() -> provider.confirm("expired"))
            .isInstanceOf(RailNotAvailableException.class).hasMessage("Expired");
    }

    private static void assertRailTimestamp(String timestamp, String expectedLocalTime) {
        OffsetDateTime value = OffsetDateTime.parse(timestamp);
        assertThat(value.toLocalDateTime()).isEqualTo(LocalDateTime.parse(expectedLocalTime));
        assertThat(ZoneId.of("Africa/Casablanca").getRules().getValidOffsets(value.toLocalDateTime()))
            .contains(value.getOffset());
    }
}
