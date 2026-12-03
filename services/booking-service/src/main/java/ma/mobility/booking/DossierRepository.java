package ma.mobility.booking;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface DossierRepository extends JpaRepository<Dossier, String> {
    Optional<Dossier> findBySagaId(String sagaId);
}
