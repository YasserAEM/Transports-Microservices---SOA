package ma.mobility.carsharing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import ma.mobility.canonical.MobilityProvider;
import ma.mobility.canonical.Offer;
import ma.mobility.canonical.TransportMode;
import ma.mobility.idempotency.BusinessRejection;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Implémentation native du contrat Provider v1 pour l'autopartage.
 *
 * <p>Même cycle de vie que les deux partenaires fournis : un hold retire du stock et expire après
 * 10 minutes, un confirm produit un bookingRef, un cancel accepte un holdId actif ou un bookingRef
 * confirmé et ne lève jamais d'erreur pour une référence inconnue ou déjà annulée.
 */
@Service
class CarProvider implements MobilityProvider {
    static final String PREFIX = "CAR:";
    private static final ZoneId LOCAL_ZONE = ZoneId.of("Africa/Casablanca");

    private final VehicleRepository vehicles;
    private final CarHoldRepository holds;
    private final Clock clock;
    private final Duration holdTtl;

    CarProvider(VehicleRepository vehicles, CarHoldRepository holds, Clock clock,
                @Value("${carsharing.hold-ttl:PT10M}") Duration holdTtl) {
        this.vehicles = vehicles;
        this.holds = holds;
        this.clock = clock;
        this.holdTtl = holdTtl;
    }

    @Override
    @Transactional
    public List<Offer> search(String origin, String destination, String date) {
        releaseExpired();
        return vehicles
            .findByOriginIgnoreCaseAndDestinationIgnoreCaseAndServiceDateOrderByDepartureTime(
                origin, destination, LocalDate.parse(date))
            .stream().map(CarProvider::toOffer).toList();
    }

    // noRollbackFor : un refus métier ne doit pas annuler la libération des maintiens expirés.
    @Override
    @Transactional(noRollbackFor = BusinessRejection.class)
    public String hold(String offerId, int quantity) {
        validateHold(offerId, quantity);
        releaseExpired();
        String vehicleId = offerId.substring(PREFIX.length());
        if (!vehicles.existsById(vehicleId)) {
            throw new BusinessRejection("Unknown vehicle " + vehicleId);
        }
        if (vehicles.take(vehicleId, quantity) == 0) {
            throw new BusinessRejection("Not enough vehicles available");
        }
        Instant now = clock.instant();
        CarHold hold = new CarHold(UUID.randomUUID().toString(), vehicleId, quantity, now,
            now.plus(holdTtl));
        holds.save(hold);
        return hold.getHoldId();
    }

    @Override
    @Transactional(noRollbackFor = BusinessRejection.class)
    public String confirm(String holdId) {
        releaseExpired();
        var already = holds.findByHoldIdAndStatus(holdId, CarHold.Status.CONFIRMED);
        if (already.isPresent()) {
            return already.get().getBookingRef();
        }
        String bookingRef = "CARBK-" + UUID.randomUUID();
        int confirmed = holds.confirm(holdId, CarHold.Status.HELD, CarHold.Status.CONFIRMED,
            bookingRef, clock.instant());
        if (confirmed == 0) {
            throw new BusinessRejection("Hold " + holdId + " is unknown, expired or cancelled");
        }
        return bookingRef;
    }

    @Override
    @Transactional
    public void cancel(String reference) {
        releaseExpired();
        // Un holdId n'annule qu'un maintien actif ; un bookingRef n'annule qu'une réservation ferme.
        holds.findByHoldIdAndStatus(reference, CarHold.Status.HELD)
            .ifPresent(hold -> free(hold, CarHold.Status.HELD, CarHold.Status.CANCELLED));
        holds.findByBookingRefAndStatus(reference, CarHold.Status.CONFIRMED)
            .ifPresent(hold -> free(hold, CarHold.Status.CONFIRMED, CarHold.Status.CANCELLED));
    }

    static void validateHold(String offerId, int quantity) {
        if (offerId == null || !offerId.startsWith(PREFIX)
                || offerId.substring(PREFIX.length()).isBlank() || quantity < 1) {
            throw new IllegalArgumentException("Expected a CAR: offerId and positive quantity");
        }
    }

    private void releaseExpired() {
        holds.findByStatusAndExpiresAtBefore(CarHold.Status.HELD, clock.instant())
            .forEach(hold -> free(hold, CarHold.Status.HELD, CarHold.Status.EXPIRED));
    }

    /** Ne rend le stock que si cette transaction a gagné la transition : jamais deux fois. */
    private void free(CarHold hold, CarHold.Status from, CarHold.Status to) {
        if (holds.transition(hold.getHoldId(), from, to) == 1) {
            vehicles.release(hold.getVehicleId(), hold.getQuantity());
        }
    }

    private static Offer toOffer(Vehicle vehicle) {
        return new Offer(PREFIX + vehicle.getId(), TransportMode.CAR, vehicle.getId(),
            vehicle.getOrigin(), vehicle.getDestination(),
            timestamp(vehicle.getServiceDate(), vehicle.getDepartureTime()),
            timestamp(vehicle.getServiceDate(), vehicle.getArrivalTime()),
            vehicle.getPriceMinor(), "MAD", vehicle.getAvailable());
    }

    private static String timestamp(LocalDate date, LocalTime time) {
        return ZonedDateTime.of(date, time, LOCAL_ZONE).toOffsetDateTime()
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
