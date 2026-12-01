package ma.mobility.airbridge;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.List;
import ma.mobility.airbridge.soap.Flight;
import ma.mobility.canonical.*;
import org.springframework.stereotype.Service;

@Service
class AirProvider implements MobilityProvider {
    private static final String PREFIX = "AIR:";
    private static final ZoneId LOCAL_ZONE = ZoneId.of("Africa/Casablanca");
    private final AirSoapClient client;

    AirProvider(AirSoapClient client) {
        this.client = client;
    }

    public List<Offer> search(String origin, String destination, String date) {
        return client.search(origin, destination, date).stream().map(AirProvider::toOffer).toList();
    }

    private static Offer toOffer(Flight flight) {
        String arrival = flight.getArrival();
        return new Offer(PREFIX + flight.getFlightId(), TransportMode.AIR, flight.getFlightId(),
            flight.getOrigin(), flight.getDestination(), timestamp(flight.getDeparture()),
            arrival == null || arrival.isBlank() ? null : timestamp(arrival),
            flight.getPriceMinor(), "MAD", flight.getSeatsAvailable());
    }

    private static String timestamp(String value) {
        TemporalAccessor parsed = DateTimeFormatter.ISO_DATE_TIME.parseBest(value,
            OffsetDateTime::from, LocalDateTime::from);
        OffsetDateTime time = parsed instanceof OffsetDateTime offset ? offset
            : LocalDateTime.from(parsed).atZone(LOCAL_ZONE).toOffsetDateTime();
        return time.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    public String hold(String offerId, int quantity) {
        validateHold(offerId, quantity);
        return client.hold(offerId.substring(PREFIX.length()), quantity);
    }

    public String confirm(String holdId) {
        return client.confirm(holdId);
    }

    public void cancel(String reference) {
        client.cancel(reference);
    }

    static void validateHold(String offerId, int quantity) {
        if (offerId == null || !offerId.startsWith(PREFIX)
                || offerId.substring(PREFIX.length()).isBlank() || quantity < 1) {
            throw new IllegalArgumentException("Expected an AIR: offerId and positive quantity");
        }
    }
}
