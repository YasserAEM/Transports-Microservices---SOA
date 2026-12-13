package ma.mobility.orchestrator;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface SagaStepRepository extends JpaRepository<SagaStep, String> {
    Optional<SagaStep> findBySagaIdAndStepName(String sagaId, String stepName);

    List<SagaStep> findBySagaIdOrderByStartedAtAsc(String sagaId);
}
