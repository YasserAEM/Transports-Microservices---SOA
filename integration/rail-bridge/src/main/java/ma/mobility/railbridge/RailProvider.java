package ma.mobility.railbridge;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
import mobility.rail.RailBooking;
import org.springframework.stereotype.Service;

@Service
class RailProvider implements MobilityProvider {
    private static final Logger LOG = LoggerFactory.getLogger(RailProvider.class);
    private static final String OFFER_PREFIX = "RAIL:";
    private static final ZoneId RAIL_ZONE = ZoneId.of("Africa/Casablanca");
    private final RailCorbaClient client;

    RailProvider(RailCorbaClient client) {
        this.client = client;
    }

    @Override
    public List<Offer> search(String origin, String destination, String date) {
        RailBooking booking = client.booking();
        Trip[] trips = call("search", () -> booking.search(origin, destination, date));
        return Arrays.stream(trips)
            .map(RailProvider::toOffer)
            .toList();
    }

    @Override
    public String hold(String offerId, int quantity) {
        validateHold(offerId, quantity);
        try {
            RailBooking booking = client.booking();
            return call("hold", () -> booking.hold(offerId.substring(OFFER_PREFIX.length()), quantity));
        } catch (NotAvailable exception) {
            throw new RailNotAvailableException(exception.reason);
        }
    }

    @Override
    public String confirm(String holdId) {
        try {
            RailBooking booking = client.booking();
            return call("confirm", () -> booking.confirm(holdId));
        } catch (NotAvailable exception) {
            throw new RailNotAvailableException(exception.reason);
        }
    }

    @Override
    public void cancel(String reference) {
        RailBooking booking = client.booking();
        call("cancel", () -> {
            booking.cancel(reference);
            return null;
        });
    }

    @FunctionalInterface
    private interface RemoteCall<T, E extends Exception> {
        T invoke() throws E;
    }

    private static <T, E extends Exception> T call(String operation, RemoteCall<T, E> remote) throws E {
        Span span = GlobalOpenTelemetry.getTracer("ma.mobility.railbridge")
            .spanBuilder("corba." + operation)
            .setSpanKind(SpanKind.CLIENT)
            .setAttribute("peer.service", "rail-operator-corba")
            .setAttribute("rpc.system", "corba")
            .setAttribute("rpc.method", operation)
            .startSpan();
        try (Scope ignored = span.makeCurrent()) {
            LOG.info("Appel CORBA {}", operation);
            return remote.invoke();
        } catch (Exception failure) {
            // Partner fault text may contain caller data. Keep only the exception type.
            span.addEvent("exception", Attributes.of(AttributeKey.stringKey("exception.type"),
                failure.getClass().getName()));
            span.setStatus(StatusCode.ERROR);
            throw failure;
        } finally {
            span.end();
        }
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
