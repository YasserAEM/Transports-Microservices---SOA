package ma.mobility.gateway;

import java.security.Principal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import ma.mobility.canonical.TransportMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SearchController {
    private static final Logger log = LoggerFactory.getLogger(SearchController.class);

    private final SearchService search;

    SearchController(SearchService search) {
        this.search = search;
    }

    /**
     * 200 avec les offres, et `complete=false` plus la liste `unavailableModes` si un fournisseur manque ;
     * 503 seulement quand aucun des modes demandés n'a répondu.
     */
    @GetMapping("/v1/search")
    ResponseEntity<SearchService.SearchResponse> search(
            @RequestParam(required = false) String origin,
            @RequestParam(required = false) String destination,
            @RequestParam(required = false) String date,
            @RequestParam(required = false) String modes,
            Principal principal) {
        requireText(origin, "origin");
        requireText(destination, "destination");
        requireText(date, "date");
        validateDate(date);
        Set<TransportMode> requested = parseModes(modes);

        long start = System.nanoTime();
        SearchService.SearchResponse response = search.search(origin, destination, date, requested);
        log.info("SEARCH {}->{} {} modes={} offres={} indisponibles={} {}ms user={}", origin, destination, date,
            requested, response.offers().size(), response.unavailableModes(), (System.nanoTime() - start) / 1_000_000,
            principal.getName());

        boolean nobodyAnswered = response.unavailableModes().size() == requested.size();
        return ResponseEntity.status(nobodyAnswered ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.OK).body(response);
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new InvalidRequestException(name + " est obligatoire");
        }
    }

    private static void validateDate(String date) {
        if (!date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw new InvalidRequestException("date doit être au format AAAA-MM-JJ");
        }
        try {
            LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            throw new InvalidRequestException("date n'est pas une date valide");
        }
    }

    private static Set<TransportMode> parseModes(String modes) {
        if (modes == null || modes.isBlank()) {
            return EnumSet.allOf(TransportMode.class);
        }
        EnumSet<TransportMode> result = EnumSet.noneOf(TransportMode.class);
        for (String part : Arrays.asList(modes.split(","))) {
            try {
                result.add(TransportMode.valueOf(part.trim().toUpperCase()));
            } catch (IllegalArgumentException e) {
                throw new InvalidRequestException("modes accepte RAIL, AIR, CAR séparés par des virgules");
            }
        }
        return result;
    }
}
