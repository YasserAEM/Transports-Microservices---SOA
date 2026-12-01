package ma.mobility.idempotency;

import static ma.mobility.idempotency.ProcessedRequest.State.*;

import jakarta.annotation.PostConstruct;
import java.time.Instant;
import java.util.function.Supplier;
import org.springframework.dao.DataIntegrityViolationException;

public class RequestJournal {
    private final RequestRepository requests;

    RequestJournal(RequestRepository requests) {
        this.requests = requests;
    }

    @PostConstruct
    void recoverInterruptedCalls() {
        // Embedded H2 file mode has one owning process. No other worker is still running.
        requests.recover(IN_PROGRESS, UNCERTAIN, Instant.now());
    }

    public String hold(String key, String offerId, int quantity, Supplier<String> call) {
        return execute(new ProcessedRequest("HOLD", key, quantity + ":" + offerId, null), call);
    }

    public String confirm(String holdId, String callerKey, Supplier<String> call) {
        return execute(new ProcessedRequest("CONFIRM", holdId, holdId, callerKey), call);
    }

    private String execute(ProcessedRequest request, Supplier<String> call) {
        ProcessedRequest existing;
        try {
            existing = find(request);
            if (existing == null) {
                try {
                    // Repository transaction commits before this method can dispatch.
                    requests.saveAndFlush(request);
                } catch (DataIntegrityViolationException collision) {
                    existing = find(request);
                    if (existing == null) throw collision;
                }
            }
        } catch (RuntimeException error) {
            throw new JournalException(503, "JOURNAL_UNAVAILABLE",
                "Cannot access request journal. Retry with the same identity.", error);
        }
        if (existing != null) return replay(existing, request.parameters);

        String reference;
        try {
            reference = call.get();
            if (reference == null || reference.isBlank()) {
                throw new IllegalStateException("Missing provider reference");
            }
        } catch (BusinessRejection rejected) {
            request.rejectionReason = rejected.getMessage();
            finish(request, REJECTED);
            throw rejected;
        } catch (RuntimeException error) {
            finish(request, UNCERTAIN);
            throw uncertain(error);
        }
        request.resultRef = reference;
        finish(request, SUCCEEDED);
        return reference;
    }

    private ProcessedRequest find(ProcessedRequest request) {
        return requests.findByOperationAndRequestKey(request.operation, request.requestKey).orElse(null);
    }

    private void finish(ProcessedRequest request, ProcessedRequest.State state) {
        request.state = state;
        request.updatedAt = Instant.now();
        try {
            requests.saveAndFlush(request);
        } catch (RuntimeException error) {
            try {
                requests.fence(request.operation, request.requestKey, IN_PROGRESS, UNCERTAIN, Instant.now());
            } catch (RuntimeException unavailable) {
                // The durable claim will be fenced on restart if the database is still offline.
                error.addSuppressed(unavailable);
            }
            throw uncertain(error);
        }
    }

    private String replay(ProcessedRequest request, String parameters) {
        if (!request.parameters.equals(parameters)) {
            throw new JournalException(409, "IDEMPOTENCY_CONFLICT",
                "This key was already used with different parameters.", null);
        }
        return switch (request.state) {
            case SUCCEEDED -> request.resultRef;
            case REJECTED -> throw new BusinessRejection(request.rejectionReason);
            case IN_PROGRESS -> throw new JournalException(409, "REQUEST_IN_PROGRESS",
                "Request is being processed. Retry with the same identity.", null);
            case UNCERTAIN -> throw uncertain(null);
        };
    }

    private static JournalException uncertain(Throwable cause) {
        return new JournalException(503, "OUTCOME_UNCERTAIN",
            "Provider outcome cannot be established. Reconcile before taking further action.", cause);
    }
}
