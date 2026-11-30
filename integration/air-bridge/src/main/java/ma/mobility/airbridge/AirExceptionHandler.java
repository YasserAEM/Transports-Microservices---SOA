package ma.mobility.airbridge;

import ma.mobility.canonical.ErrorResponse;
import org.springframework.ws.WebServiceException;
import org.springframework.oxm.XmlMappingException;
import java.time.DateTimeException;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class AirExceptionHandler {
    @ExceptionHandler(AirNotAvailableException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    ErrorResponse conflict(AirNotAvailableException exception) {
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
