package ma.mobility.orchestrator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;

/**
 * Une saga de réservation. La colonne idempotency_key est unique : c'est elle qui garantit que rejouer la même
 * demande ne crée jamais une seconde saga, même si deux requêtes identiques arrivent en même temps.
 * La demande d'origine est conservée telle quelle (request_json) pour pouvoir reprendre la saga après un redémarrage.
 */
@Entity
@Table(name = "saga_instance",
    uniqueConstraints = @UniqueConstraint(name = "uk_saga_idempotency_key", columnNames = "idempotency_key"))
public class SagaInstance {
    @Id
    @Column(name = "saga_id", length = 64)
    private String sagaId;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "request_json", nullable = false, length = 100000)
    private String requestJson;

    @Column(name = "user_id", length = 128)
    private String userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private SagaStatus status;

    @Column(name = "dossier_id", length = 64)
    private String dossierId;

    @Column(name = "failure_reason", length = 512)
    private String failureReason;

    /** Vrai dès qu'un échec impose d'annuler ce qui a été réservé ; la compensation se poursuit même après un redémarrage. */
    private Boolean compensating;

    /** Échec forcé de démonstration (par exemple CONFIRM_AIR), ou null. Voir {@link DemoMode}. */
    @Column(name = "demo_fail_at", length = 32)
    private String demoFailAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SagaInstance() {
    }

    SagaInstance(String sagaId, String idempotencyKey, String requestHash, String requestJson, String userId,
                 Instant now) {
        this(sagaId, idempotencyKey, requestHash, requestJson, userId, null, now);
    }

    SagaInstance(String sagaId, String idempotencyKey, String requestHash, String requestJson, String userId,
                 String demoFailAt, Instant now) {
        this.demoFailAt = demoFailAt;
        this.sagaId = sagaId;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.requestJson = requestJson;
        this.userId = userId;
        this.status = SagaStatus.PENDING;
        this.createdAt = now;
        this.updatedAt = now;
    }

    String sagaId() {
        return sagaId;
    }

    String requestHash() {
        return requestHash;
    }

    String requestJson() {
        return requestJson;
    }

    SagaStatus status() {
        return status;
    }

    String demoFailAt() {
        return demoFailAt;
    }

    boolean isCompensating() {
        return Boolean.TRUE.equals(compensating);
    }

    String failureReason() {
        return failureReason;
    }

    void beginCompensation(String reason, Instant now) {
        this.compensating = Boolean.TRUE;
        this.failureReason = reason == null ? null : reason.substring(0, Math.min(reason.length(), 500));
        this.updatedAt = now;
    }

    /** Tout ce qui avait été réservé est annulé. Le dossier annulé n'est pas exposé : dossierId reste réservé à CONFIRMED. */
    void markCompensated(Instant now) {
        this.status = SagaStatus.COMPENSATED;
        this.updatedAt = now;
    }

    void markConfirmed(String dossierId, Instant now) {
        this.status = SagaStatus.CONFIRMED;
        this.dossierId = dossierId;
        this.updatedAt = now;
    }

    void markFailed(String reason, Instant now) {
        this.status = SagaStatus.FAILED;
        this.failureReason = reason == null ? null : reason.substring(0, Math.min(reason.length(), 500));
        this.updatedAt = now;
    }

    SagaStatusResponse toResponse() {
        return new SagaStatusResponse(sagaId, status, dossierId, failureReason);
    }
}
