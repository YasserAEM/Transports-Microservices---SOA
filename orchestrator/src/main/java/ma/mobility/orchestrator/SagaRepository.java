package ma.mobility.orchestrator;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface SagaRepository extends JpaRepository<SagaInstance, String> {
    Optional<SagaInstance> findByIdempotencyKey(String idempotencyKey);

    List<SagaInstance> findByStatus(SagaStatus status);
}
