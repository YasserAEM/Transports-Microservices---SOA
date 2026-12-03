package ma.mobility.pricing;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/quotes")
class QuoteController {
    private final QuoteService service;

    QuoteController(QuoteService service) {
        this.service = service;
    }

    @PostMapping
    QuoteResponse create(@RequestBody QuoteRequest request) {
        return service.create(request);
    }

    @GetMapping("/{quoteId}")
    QuoteResponse get(@PathVariable String quoteId) {
        return service.find(quoteId);
    }
}
