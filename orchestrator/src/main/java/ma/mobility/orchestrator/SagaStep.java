package ma.mobility.orchestrator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import ma.mobility.canonical.TransportMode;

/**
 * Une étape d'une saga. Elle est écrite STARTED avant l'appel au service distant, puis DONE (avec la référence reçue :
 * holdId, bookingRef, dossierId...) juste après. Après un plantage, une étape STARTED est rejouée avec la même clé
 * d'idempotence, une étape DONE n'est jamais refaite.
 */
@Entity
@Table(name = "saga_step",
    uniqueConstraints = @UniqueConstraint(name = "uk_saga_step", columnNames = {"saga_id", "step_name"}))
public class SagaStep {
    @Id
    @Column(name = "step_id", length = 36)
    private String stepId;

    @Column(name = "saga_id", nullable = false, length = 64)
    private String sagaId;

    @Column(name = "step_name", nullable = false, length = 200)
    private String stepName;

    @Enumerated(EnumType.STRING)
    @Column(length = 8)
    private TransportMode mode;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private SagaStepStatus status;

    @Column(length = 256)
    private String reference;

    @Column(length = 512)
    private String error;

    @Column(name = "error_code", length = 64)
    private String errorCode;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    protected SagaStep() {
    }

    SagaStep(String sagaId, String stepName, TransportMode mode, Instant now) {
        this.stepId = UUID.randomUUID().toString();
        this.sagaId = sagaId;
        this.stepName = stepName;
        this.mode = mode;
        this.status = SagaStepStatus.STARTED;
        this.startedAt = now;
    }

    String stepName() {
        return stepName;
    }

    TransportMode mode() {
        return mode;
    }

    String errorCode() {
        return errorCode;
    }

    SagaStepStatus status() {
        return status;
    }

    String reference() {
        return reference;
    }

    String error() {
        return error;
    }

    int attempts() {
        return attempts;
    }

    void start(Instant now) {
        this.status = SagaStepStatus.STARTED;
        this.attempts++;
        this.error = null;
        this.errorCode = null;
        this.startedAt = now;
        this.finishedAt = null;
    }

    void done(String reference, Instant now) {
        this.status = SagaStepStatus.DONE;
        this.reference = reference;
        this.finishedAt = now;
    }

    void fail(String error, String errorCode, Instant now) {
        this.status = SagaStepStatus.FAILED;
        this.errorCode = errorCode;
        this.error = error == null ? null : error.substring(0, Math.min(error.length(), 500));
        this.finishedAt = now;
    }
}
