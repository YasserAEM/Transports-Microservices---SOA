package ma.mobility.orchestrator;

import ma.mobility.canonical.ErrorResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class OrchestratorExceptionHandler {
    @ExceptionHandler(InvalidSagaRequestException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ErrorResponse invalid(InvalidSagaRequestException exception) {
        return new ErrorResponse("INVALID_REQUEST", exception.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ErrorResponse unreadable() {
        return new ErrorResponse("INVALID_REQUEST", "Corps de requête illisible");
    }

    @ExceptionHandler(SagaConflictException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    ErrorResponse conflict(SagaConflictException exception) {
        return new ErrorResponse("IDEMPOTENCY_CONFLICT", exception.getMessage());
    }

    @ExceptionHandler(DataAccessException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    ErrorResponse databaseUnavailable() {
        return new ErrorResponse("ORCHESTRATOR_UNAVAILABLE", "Base de l'orchestrateur indisponible");
    }

    @ExceptionHandler(SagaNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    ErrorResponse notFound(SagaNotFoundException exception) {
        return new ErrorResponse("NOT_FOUND", exception.getMessage());
    }
}
