package it.trinacria.web;

import it.trinacria.market.OrderRejected;
import it.trinacria.market.TradingEngine;
import it.trinacria.price.PriceSource;
import it.trinacria.security.RateLimiter;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Ogni errore diventa un messaggio leggibile, senza dettagli interni. */
@RestControllerAdvice
class Errors {

    private static final Logger log = LoggerFactory.getLogger(Errors.class);

    private static ResponseEntity<Map<String, String>> answer(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("message", message));
    }

    @ExceptionHandler
    ResponseEntity<?> rejected(OrderRejected e) {
        return answer(HttpStatus.UNPROCESSABLE_CONTENT, e.getMessage());
    }

    @ExceptionHandler
    ResponseEntity<?> tooMany(RateLimiter.TooMany e) {
        return answer(HttpStatus.TOO_MANY_REQUESTS, e.getMessage());
    }

    @ExceptionHandler({TradingEngine.EngineBusy.class, PriceSource.Unavailable.class})
    ResponseEntity<?> unavailable(RuntimeException e) {
        return answer(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    @ExceptionHandler({TradingEngine.NotFound.class, NoResourceFoundException.class})
    ResponseEntity<?> notFound(Exception e) {
        return answer(HttpStatus.NOT_FOUND, "Non trovato");
    }

    @ExceptionHandler
    ResponseEntity<?> invalid(MethodArgumentNotValidException e) {
        var error = e.getFieldError();
        return answer(HttpStatus.BAD_REQUEST, error == null || error.isBindingFailure() ? "Dati non validi." : error.getDefaultMessage());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            HandlerMethodValidationException.class, ServletRequestBindingException.class})
    ResponseEntity<?> unreadable(Exception e) {
        return answer(HttpStatus.BAD_REQUEST, "Dati non validi.");
    }

    @ExceptionHandler
    ResponseEntity<?> method(HttpRequestMethodNotSupportedException e) {
        return answer(HttpStatus.METHOD_NOT_ALLOWED, "Metodo non permesso.");
    }

    @ExceptionHandler({HttpMediaTypeNotSupportedException.class, HttpMediaTypeNotAcceptableException.class})
    ResponseEntity<?> type(Exception e) {
        return answer(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Formato non supportato.");
    }

    @ExceptionHandler
    ResponseEntity<?> unexpected(Exception e) {
        log.error("Errore imprevisto", e);
        return answer(HttpStatus.INTERNAL_SERVER_ERROR, "Qualcosa è andato storto: riprova.");
    }
}
