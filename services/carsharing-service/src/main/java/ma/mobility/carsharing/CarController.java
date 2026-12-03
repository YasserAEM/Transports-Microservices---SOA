package ma.mobility.carsharing;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import ma.mobility.canonical.ConfirmResponse;
import ma.mobility.canonical.HoldRequest;
import ma.mobility.canonical.HoldResponse;
import ma.mobility.canonical.MobilityProvider;
import ma.mobility.canonical.Offer;
import ma.mobility.idempotency.RequestJournal;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Les quatre opérations du contrat commun Provider v1 (docs/api/provider-v1.yaml). */
@RestController
@RequestMapping("/v1")
class CarController {
    private final MobilityProvider provider;
    private final RequestJournal journal;

    CarController(MobilityProvider provider, RequestJournal journal) {
        this.provider = provider;
        this.journal = journal;
    }

    @GetMapping("/offers")
    List<Offer> search(@RequestParam String origin, @RequestParam String destination,
                       @RequestParam String date) {
        requireText(origin, "origin");
        requireText(destination, "destination");
        if (!date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw new IllegalArgumentException("Expected date in YYYY-MM-DD format");
        }
        try {
            LocalDate.parse(date);
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("Invalid calendar date", exception);
        }
        return provider.search(origin, destination, date);
    }

    @PostMapping("/holds")
    HoldResponse hold(@RequestHeader("Idempotency-Key") String key, @RequestBody HoldRequest request) {
        requireText(key, "Idempotency-Key");
        CarProvider.validateHold(request.offerId(), request.quantity());
        return new HoldResponse(journal.hold(key, request.offerId(), request.quantity(),
            () -> provider.hold(request.offerId(), request.quantity())));
    }

    @PostMapping("/holds/{holdId}/confirm")
    ConfirmResponse confirm(@PathVariable String holdId,
                            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        requireText(holdId, "holdId");
        return new ConfirmResponse(journal.confirm(holdId, key, () -> provider.confirm(holdId)));
    }

    @PostMapping("/bookings/{reference}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@PathVariable String reference) {
        requireText(reference, "reference");
        provider.cancel(reference);
    }

    private static void requireText(String value, String field) {
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
    }
}
