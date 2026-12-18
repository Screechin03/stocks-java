package com.stocks.order.api;

import com.stocks.order.ledger.LedgerClient.LedgerUnavailableException;
import com.stocks.order.service.OrderExceptions.HoldExpiredException;
import com.stocks.order.service.OrderExceptions.OrderNotCancellableException;
import com.stocks.order.service.OrderExceptions.OrderNotFoundException;
import com.stocks.order.service.OrderExceptions.OrderRejectedException;
import com.stocks.order.service.OrderExceptions.TriggerNotFoundException;
import com.stocks.order.service.OrderExceptions.TriggerOverException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * One place that maps exceptions to HTTP responses, so controllers and services never build error responses.
 * ProblemDetail is the RFC 9457 standard error body: {"type", "title", "status", "detail", "instance"}.
 *
 * Framework errors (malformed JSON, failed @Valid, missing header) are handled by Spring Boot because
 * spring.mvc.problemdetails.enabled=true in application.yml, so they get the same format.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(OrderRejectedException.class)
    ProblemDetail rejected(OrderRejectedException e) {
        return problem(HttpStatus.BAD_REQUEST, "Order rejected", e.getMessage());
    }

    @ExceptionHandler(OrderNotFoundException.class)
    ProblemDetail notFound(OrderNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "Order not found", e.getMessage());
    }

    @ExceptionHandler(OrderNotCancellableException.class)
    ProblemDetail notCancellable(OrderNotCancellableException e) {
        return problem(HttpStatus.CONFLICT, "Order not cancellable", e.getMessage());
    }

    @ExceptionHandler(TriggerNotFoundException.class)
    ProblemDetail notFound(TriggerNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "Trigger not found", e.getMessage());
    }

    @ExceptionHandler(TriggerOverException.class)
    ProblemDetail over(TriggerOverException e) {
        return problem(HttpStatus.CONFLICT, "Trigger is over", e.getMessage());
    }

    /** Ledger down or too slow: we can't reserve funds, so we can't accept the order. 503 = "retry later". */
    @ExceptionHandler({LedgerUnavailableException.class, HoldExpiredException.class})
    ProblemDetail couldNotReserve(RuntimeException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "Service unavailable", "order could not be accepted, please retry");
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setTitle(title);
        return pd;
    }
}
