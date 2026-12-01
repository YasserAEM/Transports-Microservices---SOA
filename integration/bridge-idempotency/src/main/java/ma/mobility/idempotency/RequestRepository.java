package ma.mobility.idempotency;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

interface RequestRepository extends JpaRepository<ProcessedRequest, Long> {
    Optional<ProcessedRequest> findByOperationAndRequestKey(String operation, String requestKey);

    // Only fence a surviving claim: a commit whose acknowledgement was lost may have succeeded.
    @Transactional
    @Modifying
    @Query("""
        update ProcessedRequest r set r.state = :next, r.updatedAt = :now
        where r.operation = :operation and r.requestKey = :key and r.state = :previous
        """)
    int fence(String operation, String key, ProcessedRequest.State previous,
              ProcessedRequest.State next, Instant now);

    @Transactional
    @Modifying
    @Query("update ProcessedRequest r set r.state = :next, r.updatedAt = :now where r.state = :previous")
    int recover(ProcessedRequest.State previous, ProcessedRequest.State next, Instant now);
}
