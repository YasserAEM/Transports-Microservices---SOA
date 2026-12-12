package ma.mobility.orchestrator;

import org.slf4j.MDC;

final class Tracing {
    private Tracing() {
    }

    /** Identifiant de la trace OpenTelemetry en cours (posé dans le MDC par l'agent), ou null hors d'une trace. */
    static String currentTraceId() {
        String traceId = MDC.get("trace_id");
        return traceId == null || traceId.isBlank() ? null : traceId;
    }
}
