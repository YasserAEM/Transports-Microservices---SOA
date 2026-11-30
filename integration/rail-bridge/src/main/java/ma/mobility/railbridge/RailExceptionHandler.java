package ma.mobility.railbridge;

import ma.mobility.canonical.ErrorResponse;
import org.omg.CORBA.SystemException;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class RailExceptionHandler {
    @ExceptionHandler(RailNotAvailableException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    ErrorResponse conflict(RailNotAvailableException exception) {
        return new ErrorResponse("NOT_AVAILABLE", exception.getMessage());
    }

    @ExceptionHandler({RailUnavailableException.class, SystemException.class})
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    ErrorResponse unavailable() {
        return new ErrorResponse("PROVIDER_UNAVAILABLE", "Rail operator unreachable");
    }

    @ExceptionHandler({IllegalArgumentException.class,
        ServletRequestBindingException.class, HttpMessageNotReadableException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ErrorResponse invalidRequest() {
        return new ErrorResponse("INVALID_REQUEST", "Invalid request parameters or body");
    }
}
