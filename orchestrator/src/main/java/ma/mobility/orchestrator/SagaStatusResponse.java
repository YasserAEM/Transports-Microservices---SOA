package ma.mobility.orchestrator;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Corps de {@code GET /v1/sagas/{id}} ; {@code dossierId} et {@code failureReason} sont absents tant qu'ils n'existent pas. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SagaStatusResponse(String sagaId, SagaStatus status, String dossierId, String failureReason) {}
