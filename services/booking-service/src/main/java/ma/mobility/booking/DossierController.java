package ma.mobility.booking;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/dossiers")
class DossierController {
    private final DossierService service;

    DossierController(DossierService service) {
        this.service = service;
    }

    /** 201 à la création, 200 quand la même saga est rejouée : le dossier renvoyé est le même. */
    @PostMapping
    ResponseEntity<DossierResponse> create(@RequestBody DossierRequest request) {
        DossierService.Result result = service.create(request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.dossier());
    }

    @GetMapping("/{dossierId}")
    DossierResponse get(@PathVariable String dossierId) {
        return service.find(dossierId);
    }

    @GetMapping
    DossierResponse getBySaga(@RequestParam String sagaId) {
        return service.findBySaga(sagaId);
    }
}
