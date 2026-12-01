package ma.mobility.airbridge;

import java.time.DateTimeException;
import ma.mobility.canonical.ErrorResponse;
import ma.mobility.idempotency.BusinessRejection;
import ma.mobility.idempotency.JournalException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.oxm.XmlMappingException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.ws.WebServiceException;

@RestControllerAdvice
class AirExceptionHandler {
    @ExceptionHandler(JournalException.class)
    ResponseEntity<ErrorResponse> journalError(JournalException error) {
        return ResponseEntity.status(error.status())
            .body(new ErrorResponse(error.code(), error.getMessage()));
    }

    @ExceptionHandler(BusinessRejection.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    ErrorResponse conflict(BusinessRejection exception) {
        return new ErrorResponse("NOT_AVAILABLE", exception.getMessage());
    }

    @ExceptionHandler({WebServiceException.class, XmlMappingException.class, DateTimeException.class})
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    ErrorResponse unavailable() {
        return new ErrorResponse("PROVIDER_UNAVAILABLE", "Air partner unavailable");
    }

    @ExceptionHandler({IllegalArgumentException.class,
        ServletRequestBindingException.class, HttpMessageNotReadableException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ErrorResponse invalidRequest() {
        return new ErrorResponse("INVALID_REQUEST", "Invalid request parameters or body");
    }
}
