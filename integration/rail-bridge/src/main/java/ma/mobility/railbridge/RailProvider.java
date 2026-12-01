package ma.mobility.railbridge;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import ma.mobility.canonical.MobilityProvider;
import ma.mobility.canonical.Offer;
import ma.mobility.canonical.TransportMode;
import mobility.rail.NotAvailable;
import mobility.rail.Trip;
import org.springframework.stereotype.Service;

@Service
class RailProvider implements MobilityProvider {
    private static final String OFFER_PREFIX = "RAIL:";
    private static final ZoneId RAIL_ZONE = ZoneId.of("Africa/Casablanca");
    private final RailCorbaClient client;

    RailProvider(RailCorbaClient client) {
        this.client = client;
    }

    @Override
    public List<Offer> search(String origin, String destination, String date) {
        return Arrays.stream(client.booking().search(origin, destination, date))
            .map(RailProvider::toOffer)
            .toList();
    }

    @Override
    public String hold(String offerId, int quantity) {
        validateHold(offerId, quantity);
        try {
            return client.booking().hold(offerId.substring(OFFER_PREFIX.length()), quantity);
        } catch (NotAvailable exception) {
            throw new RailNotAvailableException(exception.reason);
        }
    }

    @Override
    public String confirm(String holdId) {
        try {
            return client.booking().confirm(holdId);
        } catch (NotAvailable exception) {
            throw new RailNotAvailableException(exception.reason);
        }
    }

    @Override
    public void cancel(String reference) {
        client.booking().cancel(reference);
    }

    private static Offer toOffer(Trip trip) {
        String arrival = trip.arrival == null || trip.arrival.isBlank() ? null : withOffset(trip.arrival);
        return new Offer(OFFER_PREFIX + trip.tripId, TransportMode.RAIL, trip.tripId,
            trip.origin, trip.destination, withOffset(trip.departure), arrival,
            trip.priceMinor, "MAD", trip.seatsAvailable);
    }

    private static String withOffset(String timestamp) {
        return LocalDateTime.parse(timestamp).atZone(RAIL_ZONE)
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }

    static void validateHold(String offerId, int quantity) {
        if (offerId == null || !offerId.startsWith(OFFER_PREFIX)
                || offerId.substring(OFFER_PREFIX.length()).isBlank() || quantity < 1) {
            throw new IllegalArgumentException("Expected a RAIL: offerId and quantity of at least 1");
        }
    }
}
