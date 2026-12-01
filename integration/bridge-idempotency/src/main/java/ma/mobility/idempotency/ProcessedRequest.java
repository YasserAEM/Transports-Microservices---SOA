package ma.mobility.idempotency;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "processed_requests", uniqueConstraints =
    @UniqueConstraint(columnNames = {"operation", "request_key"}))
class ProcessedRequest {
    enum State { IN_PROGRESS, SUCCEEDED, REJECTED, UNCERTAIN }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    String operation;
    @Column(name = "request_key", columnDefinition = "varchar", nullable = false)
    String requestKey;
    @Column(columnDefinition = "varchar", nullable = false)
    String parameters;
    @Column(columnDefinition = "varchar")
    String callerKey;
    @Enumerated(EnumType.STRING) @Column(nullable = false)
    State state;
    @Column(columnDefinition = "varchar")
    String resultRef;
    @Column(columnDefinition = "varchar")
    String rejectionReason;
    @Column(nullable = false)
    Instant createdAt;
    @Column(nullable = false)
    Instant updatedAt;

    protected ProcessedRequest() {}

    ProcessedRequest(String operation, String key, String parameters, String callerKey) {
        this.operation = operation;
        this.requestKey = key;
        this.parameters = parameters;
        this.callerKey = callerKey;
        state = State.IN_PROGRESS;
        createdAt = updatedAt = Instant.now();
    }
}
